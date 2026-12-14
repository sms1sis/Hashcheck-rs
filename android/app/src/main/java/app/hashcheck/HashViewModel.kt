package app.hashcheck

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger

enum class InputMode { Text, File, Folder }

data class HashResult(val algorithm: String, val hex: String)

/** One file of a hashed folder: either [hex] or [error] is set. */
data class FolderItem(val path: String, val hex: String?, val error: String?)

/** Upper limit on files hashed at once; more mostly adds heat and contention. */
private const val MAX_FOLDER_WORKERS = 4

/** Thrown inside a hashing job when the user pressed Cancel. */
private class HashingCancelled : Exception()

/**
 * All state and logic of the single screen. The hashing itself happens in
 * Rust (see [NativeBridge]); this class only picks files, feeds descriptors
 * to it and keeps the UI state.
 */
class HashViewModel(application: Application) : AndroidViewModel(application) {

    val algorithmNames: List<String> = NativeBridge.algorithms().toList()
    val weakAlgorithms: Set<String> = NativeBridge.weakAlgorithms().toSet()

    var mode by mutableStateOf(InputMode.Text)
        private set
    var text by mutableStateOf("")
        private set
    var selected by mutableStateOf(setOf("SHA-256"))
        private set
    var expected by mutableStateOf("")
        private set

    var fileName by mutableStateOf<String?>(null)
        private set
    var fileSize by mutableStateOf<Long?>(null)
        private set
    var folderName by mutableStateOf<String?>(null)
        private set

    var results by mutableStateOf<List<HashResult>>(emptyList())
        private set
    val folderItems = mutableStateListOf<FolderItem>()
    var folderAlgorithm by mutableStateOf<String?>(null)
        private set

    /** `null` = idle, negative = busy with unknown progress, otherwise 0..1. */
    var progress by mutableStateOf<Float?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val busy: Boolean get() = progress != null

    private var fileUri: Uri? = null
    private var folderUri: Uri? = null
    private var job: Job? = null

    @Volatile
    private var cancelRequested = false

    // ---- input -----------------------------------------------------------

    fun selectMode(newMode: InputMode) {
        if (busy || newMode == mode) return
        mode = newMode
        clearOutput()
        // Folder mode hashes with one algorithm at a time.
        if (newMode == InputMode.Folder && selected.size > 1) {
            selected = setOf(algorithmNames.first { it in selected })
        }
    }

    fun updateText(value: String) {
        text = value
    }

    fun toggleAlgorithm(name: String) {
        if (busy) return
        selected = when {
            mode == InputMode.Folder -> setOf(name)
            name in selected -> if (selected.size > 1) selected - name else selected
            else -> selected + name
        }
    }

    /** Set the expected hash; if its length points to an algorithm that is not selected, select it. */
    fun updateExpected(value: String) {
        expected = value
        val candidates = NativeBridge.detectAlgorithms(value)
        if (candidates.isNotEmpty() && candidates.none { it in selected }) {
            selected = setOf(candidates[0])
        }
    }

    fun onFilePicked(uri: Uri) {
        fileUri = uri
        val (name, size) = queryNameAndSize(uri)
        fileName = name ?: uri.lastPathSegment ?: "file"
        fileSize = size
        clearOutput()
    }

    fun onFolderPicked(uri: Uri) {
        folderUri = uri
        folderName = DocumentFile.fromTreeUri(getApplication<Application>(), uri)?.name ?: "folder"
        clearOutput()
    }

    /** The user picked a `SHA256SUMS`-style file: take the hash for the chosen file from it and verify. */
    fun onChecksumFilePicked(uri: Uri) {
        val name = fileName
        if (fileUri == null || name == null) {
            error = "Choose the file to check first, then its checksum file."
            return
        }
        viewModelScope.launch {
            try {
                val content = withContext(Dispatchers.IO) { readSmallText(uri) }
                val hit = NativeBridge.lookupChecksum(content, name)
                if (hit.isEmpty()) {
                    error = "That checksum file has no entry for \"$name\"."
                    return@launch
                }
                updateExpected(hit[0])
                if (hit[1].isNotEmpty() && hit[1] in algorithmNames) selected = setOf(hit[1])
                compute() // clears old output, so set the note afterwards
                message = "Took the hash for \"$name\" from the checksum file."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not read the checksum file."
            }
        }
    }

    // ---- hashing ---------------------------------------------------------

    fun compute() {
        if (busy) return
        val algos = algorithmNames.filter { it in selected }
        if (algos.isEmpty()) {
            error = "Pick at least one algorithm."
            return
        }
        when (mode) {
            InputMode.Text -> start {
                val digests = withContext(Dispatchers.Default) {
                    algos.map { HashResult(it, NativeBridge.hashText(it, text)) }
                }
                results = digests
            }

            InputMode.File -> {
                val uri = fileUri
                if (uri == null) {
                    error = "Choose a file first."
                    return
                }
                val total = fileSize
                start {
                    val digests = withContext(Dispatchers.IO) {
                        hashUri(uri, algos) { read ->
                            progress = if (total != null && total > 0) {
                                (read.toFloat() / total).coerceIn(0f, 1f)
                            } else {
                                -1f
                            }
                        }
                    }
                    results = algos.zip(digests).map { (a, h) -> HashResult(a, h) }
                }
            }

            InputMode.Folder -> {
                val tree = folderUri
                if (tree == null) {
                    error = "Choose a folder first."
                    return
                }
                val algo = algos.first()
                folderAlgorithm = algo
                start { hashFolder(tree, algo) }
            }
        }
    }

    /** Remove computed hashes and messages. The chosen input is kept. */
    fun clearResults() {
        if (!busy) clearOutput()
    }

    fun cancel() {
        cancelRequested = true
    }

    private fun start(block: suspend () -> Unit) {
        cancelRequested = false
        clearOutput()
        progress = -1f
        job = viewModelScope.launch {
            try {
                block()
            } catch (e: HashingCancelled) {
                message = "Cancelled."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            } finally {
                progress = null
            }
        }
    }

    /** Hash a content URI with the Rust core. The descriptor's ownership moves to native code. */
    private fun hashUri(uri: Uri, algos: List<String>, onBytes: (Long) -> Unit = {}): List<String> {
        val pfd = getApplication<Application>().contentResolver.openFileDescriptor(uri, "r")
            ?: throw IOException("Cannot open the file.")
        val fd = pfd.detachFd()
        try {
            val listener = ProgressListener { read ->
                onBytes(read)
                !cancelRequested
            }
            return NativeBridge.hashFd(algos.toTypedArray(), fd, listener).toList()
        } catch (e: CancellationException) {
            throw HashingCancelled()
        }
    }

    private suspend fun hashFolder(tree: Uri, algo: String) {
        withContext(Dispatchers.IO) {
            val root = DocumentFile.fromTreeUri(getApplication<Application>(), tree)
                ?: throw IOException("Cannot open the folder.")
            val files = ArrayList<Pair<String, Uri>>()
            collectFiles(root, "", files)

            // Hash a few files at once. Results are published in file order.
            val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_FOLDER_WORKERS)
            val results = arrayOfNulls<FolderItem>(files.size)
            val next = AtomicInteger(0)
            val lock = Any()
            var done = 0
            var published = 0
            coroutineScope {
                repeat(workers) {
                    launch {
                        while (true) {
                            if (cancelRequested) throw HashingCancelled()
                            val index = next.getAndIncrement()
                            if (index >= files.size) break
                            val (path, uri) = files[index]
                            val item = try {
                                FolderItem(path, hashUri(uri, listOf(algo)).first(), null)
                            } catch (e: HashingCancelled) {
                                throw e
                            } catch (e: Exception) {
                                FolderItem(path, null, e.message ?: "Could not read this file.")
                            }
                            synchronized(lock) {
                                results[index] = item
                                done++
                                progress = done.toFloat() / files.size
                                while (published < results.size && results[published] != null) {
                                    folderItems.add(results[published]!!)
                                    published++
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun collectFiles(dir: DocumentFile, prefix: String, out: MutableList<Pair<String, Uri>>) {
        val children = dir.listFiles().sortedBy { it.name?.lowercase() ?: "" }
        for (child in children) {
            val name = child.name ?: continue
            val path = if (prefix.isEmpty()) name else "$prefix/$name"
            if (child.isDirectory) {
                collectFiles(child, path, out)
            } else if (child.isFile) {
                out.add(path to child.uri)
            }
        }
    }

    // ---- results ---------------------------------------------------------

    /** `sha256sum`-style text for the hashed folder; unreadable files are left out. */
    fun folderChecksumFile(): String =
        folderItems.filter { it.hex != null }.joinToString("") { "${it.hex}  ${it.path}\n" }

    /** Name of the result matching the expected hash, `""` if none matches, `null` if there is nothing to compare. */
    fun matchedAlgorithm(): String? {
        if (expected.isBlank() || results.isEmpty()) return null
        return results.firstOrNull { NativeBridge.compare(expected, it.hex) }?.algorithm ?: ""
    }

    private fun clearOutput() {
        results = emptyList()
        folderItems.clear()
        folderAlgorithm = null
        message = null
        error = null
    }

    // ---- helpers ---------------------------------------------------------

    private fun queryNameAndSize(uri: Uri): Pair<String?, Long?> {
        var name: String? = null
        var size: Long? = null
        val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        getApplication<Application>().contentResolver.query(uri, columns, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val s = c.getColumnIndex(OpenableColumns.SIZE)
                if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
            }
        }
        return name to size
    }

    /** Read a small text file (a checksum list) as UTF-8, refusing anything over 2 MB. */
    private fun readSmallText(uri: Uri): String {
        val limit = 2_000_000
        val stream = getApplication<Application>().contentResolver.openInputStream(uri)
            ?: throw IOException("Cannot open the checksum file.")
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > limit) throw IOException("That does not look like a checksum file (too large).")
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
    }
}
