// SPDX-License-Identifier: GPL-3.0-only

package de.singular.writer

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import de.singular.writer.ui.NoteDocument
import de.singular.writer.vault.Failure
import de.singular.writer.vault.IndexedNote
import de.singular.writer.vault.NoteIndex
import de.singular.writer.vault.SaveResult
import de.singular.writer.vault.Vault
import de.singular.writer.vault.VaultFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The note in the editor: what is being typed, and the file it was made from.
 *
 * One value, so that the two cannot drift apart. [note] is the note **as the document last agreed
 * with the disk** — not whatever the index holds now. `Vault.save` compares its hash with the file
 * to notice an edit made elsewhere, and a hash taken from a later read of the folder would answer
 * for bytes the writer never saw: the save would then go straight over another device's version.
 */
data class OpenNote(val note: IndexedNote, val document: NoteDocument) {

    constructor(note: IndexedNote) : this(
        note,
        NoteDocument(note.file.name, note.note.body, note.note.tags, note.note.title.orEmpty()),
    )
}

/** What a fresh read of the folder means for the note in the editor. See [onReread]. */
enum class Reread {
    /** The file is as it was. */
    SAME,

    /** The file changed and nothing here is unsaved: show the new version. */
    RELOAD,

    /** The file changed or is gone, and there is unsaved writing: keep it, and let the save say so. */
    KEEP,

    /** The file is gone and nothing here is unsaved. */
    CLOSE,
}

/** [found] is the hash the folder now has for a note opened at [opened], or null if it has none. */
fun onReread(opened: String, found: String?, edited: Boolean): Reread = when {
    found == opened -> Reread.SAME
    edited -> Reread.KEEP
    found == null -> Reread.CLOSE
    else -> Reread.RELOAD
}

/**
 * What must outlive the screen: the folder as last read, the note in the editor, and its saving.
 *
 * Android destroys and rebuilds the activity whenever the window changes under it — leaving
 * split-screen, dark mode switching on in the evening, a new font size — and everything the
 * composition `remember`s goes with it. The open note used to be among those things, so the editor
 * closed and took the unsaved words along (issue #6). A view model is what survives a rebuild.
 *
 * It does not survive the process, and does not need to: [saveInBackground] has put the words in the
 * file by then, which is where this app keeps things.
 */
class Session(app: Application) : AndroidViewModel(app) {

    /** One for the whole app, rebuilds included: its lock is what keeps a read out of a write. */
    val vault = Vault(app)

    var index by mutableStateOf(NoteIndex(emptyList()))

    var open by mutableStateOf<OpenNote?>(null)
        private set

    /** Set by a save that found the file changed, until the writer has chosen. */
    var conflict by mutableStateOf(false)

    /** Why the last save failed, until the screen has said so. A save can finish with no screen. */
    var saveFailure by mutableStateOf<Failure?>(null)

    // The new-note dialog and what it was opened with. Here because a share hands in text, and that
    // is somebody's writing as much as an open note is.
    var naming by mutableStateOf(false)
    var namingTitle by mutableStateOf("")
    var namingBody by mutableStateOf("")

    /**
     * Never cancelled. A write that has begun has to finish and be recorded, whether or not the
     * screen that asked for it still exists. `immediate`, so that what is on the page is taken
     * during `onStop` itself rather than after a destroy that follows on its heels.
     */
    private val saving = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val saveLock = Mutex()
    private var writes = 0

    fun open(note: IndexedNote) {
        open = OpenNote(note)
        conflict = false
    }

    fun close() {
        open = null
        conflict = false
    }

    /** Cut the open note up again, after an image line came or went. Only right after a save. */
    fun rebuildDocument() {
        open = open?.let { OpenNote(it.note) }
    }

    /** The open note's file has a new name; what is being typed stays exactly where it is. */
    fun renamed(uri: Uri, name: String) {
        val current = open ?: return
        index = index.renamed(current.note, uri, name)
        current.document.name = name
        open = current.copy(note = current.note.copy(file = current.note.file.copy(uri = uri, name = name)))
    }

    /** Save the open note on the way out of the app, with nobody waiting for the answer. */
    fun saveInBackground() {
        saving.launch { saveOpen() }
    }

    /**
     * Save the open note, if it needs saving. False if it could not be, and must stay open.
     *
     * Called on leaving the editor and on the app going to the background — not on a timer and not
     * on every keystroke: each save replaces the file, which a sync client then has to carry. An
     * unchanged note is a no-op on disk — unchanged in its tags as well as in its words — so opening
     * a note and closing it writes nothing at all, which is what keeps the archive's dates intact.
     */
    suspend fun save(): Boolean = saving.async { saveOpen() }.await()

    private suspend fun saveOpen(): Boolean = saveLock.withLock {
        val (note, document) = open ?: return true
        // Never write one note's editor into another note's file. This should be impossible, the two
        // being one value — but the cost of being wrong is somebody's only copy of a song.
        if (document.name != note.file.name) return true
        when (val result = vault.save(note, document.body(), document.tags, newTitle = document.title())) {
            is SaveResult.Unchanged, is SaveResult.Refused -> true
            is SaveResult.Saved -> {
                // Updated in place, not re-read: the app wrote the bytes and verified the hash
                // itself, and waiting for the folder cost three or four seconds on every back tap.
                // The uri may be new, the swap in `Vault.save` having made a new document.
                val written = note.written(result.uri, result.text, result.hash)
                writes++
                index = index.replacing(note, written)
                open?.let { if (it.document === document) open = it.copy(note = written) }
                true
            }
            is SaveResult.Conflict -> {
                conflict = true
                false
            }
            is SaveResult.Failed -> {
                // A file that is gone is a change made elsewhere too, and keeping both is the
                // answer that writes these words down again.
                val gone = result.reason == Failure.NoteUnreadable &&
                    index.notes.none { it.file.name == note.file.name }
                if (gone) conflict = true else saveFailure = result.reason
                false
            }
        }
    }

    /** Read the folder again, and settle what that means for the open note. */
    suspend fun readFolder(): VaultFailure? {
        while (true) {
            val before = writes
            val (loaded, failure) = vault.readAll()
            // A save that ran meanwhile makes this read a mixture of before and after.
            saveLock.withLock { }
            if (writes != before) continue
            index = loaded
            open?.let { settle(it, loaded) }
            return failure
        }
    }

    private fun settle(current: OpenNote, loaded: NoteIndex) {
        val found = loaded.notes.firstOrNull { it.file.name == current.note.file.name }
        when (onReread(current.note.contentHash, found?.contentHash, current.document.differsFrom(current.note.note))) {
            Reread.SAME -> open = current.copy(note = found!!)
            Reread.RELOAD -> open(found!!)
            Reread.KEEP -> if (found != null) open = current.copy(note = current.note.copy(file = found.file))
            Reread.CLOSE -> close()
        }
    }
}
