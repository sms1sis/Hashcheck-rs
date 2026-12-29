package app.hashcheck

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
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

/** UI progress refresh interval while hashing on a background thread. */
private const val PROGRESS_TICK_MS = 60L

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

    /** Commonly used algorithms shown first when the picker is collapsed. */
    val commonAlgorithms: List<String> = listOf(
        "SHA-256", "SHA-512", "MD5", "SHA-1", "BLAKE3", "CRC-32",
    ).filter { it in algorithmNames }

    var mode by mutableStateOf(InputMode.Text)
        private set
    var text by mutableStateOf("")
        private set
    var selected by mutableStateOf(setOf("SHA-256"))
        private set
    var expected by mutableStateOf("")
        private set
    var uppercase by mutableStateOf(false)
        private set

    var fileName by mutableStateOf<String?>(null)
        private set
    var fileSize by mutableStateOf<Long?>(null)
        private set
    var folderName by mutableStateOf<String?>(null)
        private set
    var folderQuery by mutableStateOf("")
        private set

    var results by mutableStateOf<List<HashResult>>(emptyList())
        private set
    val folderItems = mutableStateListOf<FolderItem>()
    var folderAlgorithm by mutableStateOf<String?>(null)
        private set
    var folderDone by mutableStateOf(0)
        private set
    var folderTotal by mutableStateOf(0)
        private set
    var folderFailedCount by mutableStateOf(0)
        private set

    /** Memoized match state so Compose never invokes JNI during rendering. */
    var matchedAlgorithm by mutableStateOf<String?>(null)
        private set
    var matchedAlgorithms by mutableStateOf<Set<String>>(emptySet())
        private set

    /** `null` = idle, negative = busy with unknown progress, otherwise 0..1. */
    var progress by mutableStateOf<Float?>(null)
        private set
    var bytesRead by mutableStateOf(0L)
        private set
    var speedBytesPerSec by mutableStateOf<Double?>(null)
        private set
    var elapsedMs by mutableStateOf<Long?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Incremented when a run produces results or an error, triggering auto-scroll. */
    var completionId by mutableStateOf(0)
        private set

    val busy: Boolean get() = progress != null

    private var fileUri: Uri? = null
    private var folderUri: Uri? = null
    private var job: Job? = null

    @Volatile
    private var cancelRequested = false

    @Volatile
    private var latestBytesRead = 0L

    override fun onCleared() {
        cancelRequested = true
        super.onCleared()
    }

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

    fun toggleUppercase() {
        uppercase = !uppercase
    }

    fun displayHex(hex: String): String = if (uppercase) hex.uppercase() else hex

    fun updateFolderQuery(query: String) {
        folderQuery = query
    }

    fun toggleAlgorithm(name: String) {
        if (busy) return
        selected = when {
            mode == InputMode.Folder -> setOf(name)
            name in selected -> if (selected.size > 1) selected - name else selected
            else -> selected + name
        }
    }

    fun selectAllAlgorithms() {
        if (busy || mode == InputMode.Folder) return
        selected = algorithmNames.toSet()
    }

    fun resetAlgorithms() {
        if (busy) return
        selected = setOf("SHA-256")
    }

    /** Set the expected hash; if its length points to an algorithm that is not selected, select it. */
    fun updateExpected(value: String) {
        expected = value
        val candidates = NativeBridge.detectAlgorithms(value)
        if (candidates.isNotEmpty() && candidates.none { it in selected }) {
            selected = setOf(candidates[0])
        }
        recomputeMatches()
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
                if (hit[1].isNotEmpty() && hit[1] in algorithmNames) {
                    selected = setOf(hit[1])
                }
                compute(initialNote = "Took the hash for \"$name\" from the checksum file.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Could not read the checksum file."
            }
        }
    }

    // ---- hashing ---------------------------------------------------------

    fun compute(initialNote: String? = null) {
        if (busy) return
        val algos = algorithmNames.filter { it in selected }
        if (algos.isEmpty()) {
            error = "Pick at least one algorithm."
            return
        }
        when (mode) {
            InputMode.Text -> start(initialNote) {
                val startNs = System.nanoTime()
                val digests = withContext(Dispatchers.Default) {
                    algos.map { HashResult(it, NativeBridge.hashText(it, text)) }
                }
                elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                results = digests
                recomputeMatches()
                completionId++
            }

            InputMode.File -> {
                val uri = fileUri
                if (uri == null) {
                    error = "Choose a file first."
                    return
                }
                val total = fileSize
                start(initialNote) {
                    latestBytesRead = 0L
                    bytesRead = 0L
                    speedBytesPerSec = null
                    val startNs = System.nanoTime()

                    // Poll progress on the main thread so JNI never touches Compose state directly.
                    val ticker = launch(Dispatchers.Main) {
                        while (isActive) {
                            val read = latestBytesRead
                            bytesRead = read
                            val elapsedSec = (System.nanoTime() - startNs) / 1e9
                            if (elapsedSec > 0.05 && read > 0L) {
                                speedBytesPerSec = read / elapsedSec
                            }
                            progress = if (total != null && total > 0L) {
                                (read.toFloat() / total).coerceIn(0f, 1f)
                            } else {
                                -1f
                            }
                            delay(PROGRESS_TICK_MS)
                        }
                    }

                    val digests = try {
                        withContext(Dispatchers.IO) {
                            hashUri(uri, algos) { read ->
                                latestBytesRead = read
                            }
                        }
                    } finally {
                        ticker.cancel()
                    }

                    val finalRead = maxOf(latestBytesRead, total ?: 0L)
                    val totalElapsedNs = (System.nanoTime() - startNs).coerceAtLeast(1L)
                    elapsedMs = totalElapsedNs / 1_000_000L
                    bytesRead = finalRead
                    if (finalRead > 0L) {
                        speedBytesPerSec = finalRead / (totalElapsedNs / 1e9)
                    }
                    results = algos.zip(digests).map { (a, h) -> HashResult(a, h) }
                    recomputeMatches()
                    completionId++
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
                start(initialNote) {
                    hashFolder(tree, algo)
                    completionId++
                }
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

    private fun start(initialNote: String? = null, block: suspend CoroutineScope.() -> Unit) {
        cancelRequested = false
        clearOutput()
        message = initialNote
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
                completionId++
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
        val startNs = System.nanoTime()
        val files = withContext(Dispatchers.IO) {
            val collected = ArrayList<Pair<String, Uri>>()
            collectFilesFast(tree, collected)
            collected
        }
        if (cancelRequested) throw HashingCancelled()
        if (files.isEmpty()) {
            elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
            message = "No files found in this folder."
            return
        }

        folderTotal = files.size
        folderDone = 0
        folderFailedCount = 0

        // Hash a few files at once; publish completed items onto the main thread in batches.
        val workers = Runtime.getRuntime().availableProcessors().coerceIn(1, MAX_FOLDER_WORKERS)
        val ordered = arrayOfNulls<FolderItem>(files.size)
        val next = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val failedCount = AtomicInteger(0)
        val lock = Any()
        var published = 0

        val ticker = viewModelScope.launch(Dispatchers.Main) {
            while (isActive) {
                val batch = ArrayList<FolderItem>()
                synchronized(lock) {
                    while (published < ordered.size && ordered[published] != null) {
                        batch.add(ordered[published]!!)
                        published++
                    }
                }
                if (batch.isNotEmpty()) folderItems.addAll(batch)
                val done = doneCount.get()
                folderDone = done
                folderFailedCount = failedCount.get()
                progress = done.toFloat() / files.size
                delay(PROGRESS_TICK_MS)
            }
        }

        try {
            withContext(Dispatchers.IO) {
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
                                    failedCount.incrementAndGet()
                                    FolderItem(path, null, e.message ?: "Could not read this file.")
                                }
                                synchronized(lock) {
                                    ordered[index] = item
                                }
                                doneCount.incrementAndGet()
                            }
                        }
                    }
                }
            }
        } finally {
            ticker.cancel()
        }

        // Flush any remaining ordered items on the main thread.
        val tail = ArrayList<FolderItem>()
        synchronized(lock) {
            while (published < ordered.size && ordered[published] != null) {
                tail.add(ordered[published]!!)
                published++
            }
        }
        if (tail.isNotEmpty()) folderItems.addAll(tail)
        folderDone = doneCount.get()
        folderFailedCount = failedCount.get()
        elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
    }

    /**
     * Traverse a SAF tree using a single cursor query per directory instead of
     * `DocumentFile.listFiles()` which performs multiple IPC queries per child.
     */
    private fun collectFilesFast(treeUri: Uri, out: MutableList<Pair<String, Uri>>) {
        val resolver = getApplication<Application>().contentResolver
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val stack = ArrayDeque<Pair<String, String>>()
        stack.addLast("" to rootDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )

        while (stack.isNotEmpty()) {
            if (cancelRequested) throw HashingCancelled()
            val (prefix, parentDocId) = stack.removeLast()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val subdirs = ArrayList<Pair<String, String>>()
            val files = ArrayList<Pair<String, Uri>>()

            resolver.query(childrenUri, projection, null, null, null)?.use { c ->
                val idIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                while (c.moveToNext()) {
                    if (cancelRequested) throw HashingCancelled()
                    if (idIdx < 0 || nameIdx < 0) continue
                    val docId = c.getString(idIdx) ?: continue
                    val name = c.getString(nameIdx) ?: continue
                    val mime = if (mimeIdx >= 0 && !c.isNull(mimeIdx)) c.getString(mimeIdx) else null
                    val path = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        subdirs.add(path to docId)
                    } else {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        files.add(path to docUri)
                    }
                }
            }

            files.sortBy { it.first.lowercase() }
            subdirs.sortByDescending { it.first.lowercase() }
            out.addAll(files)
            for (d in subdirs) stack.addLast(d)
        }
        out.sortBy { it.first.lowercase() }
    }

    // ---- results ---------------------------------------------------------

    /** `sha256sum`-style text for the hashed folder; unreadable files are left out. */
    fun folderChecksumFile(): String =
        folderItems.filter { it.hex != null }
            .joinToString("") { "${displayHex(it.hex!!)}  ${it.path}\n" }

    private fun recomputeMatches() {
        if (expected.isBlank() || results.isEmpty()) {
            matchedAlgorithm = null
            matchedAlgorithms = emptySet()
            return
        }
        val hits = results.filter { NativeBridge.compare(expected, it.hex) }.map { it.algorithm }
        matchedAlgorithms = hits.toSet()
        matchedAlgorithm = hits.firstOrNull() ?: ""
    }

    private fun clearOutput() {
        results = emptyList()
        matchedAlgorithm = null
        matchedAlgorithms = emptySet()
        folderItems.clear()
        folderAlgorithm = null
        folderDone = 0
        folderTotal = 0
        folderFailedCount = 0
        folderQuery = ""
        bytesRead = 0L
        speedBytesPerSec = null
        elapsedMs = null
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
