package app.hashcheck

/**
 * Called from native code while a file is being hashed.
 * Return `false` to cancel; the hashing call then throws
 * [java.util.concurrent.CancellationException].
 */
fun interface ProgressListener {
    fun onProgress(bytesRead: Long): Boolean
}

/**
 * Bridge to the Rust core (`crates/jni`). Every `external fun` here has a
 * matching `Java_app_hashcheck_NativeBridge_*` function in Rust, so renaming
 * this class, its package or any signature means changing the Rust side too.
 *
 * This file deliberately has no Android imports so it can be compiled and
 * tested on a desktop JVM.
 */
object NativeBridge {
    init {
        System.loadLibrary("hashcheck_jni")
    }

    /** Version of the Rust core. */
    external fun version(): String

    /** Names of every supported algorithm, in display order. */
    external fun algorithms(): Array<String>

    /** Names of algorithms that only catch accidental corruption (MD5, SHA-1, CRC-32, FNV-1a). */
    external fun weakAlgorithms(): Array<String>

    /** Hash the UTF-8 bytes of [text]. */
    external fun hashText(algorithm: String, text: String): String

    /**
     * Hash the whole file behind [fd] in one pass with every algorithm in
     * [algorithms]; digests come back in the same order.
     *
     * Takes ownership of [fd]: pass `ParcelFileDescriptor.detachFd()` and do
     * not close it yourself, even if this throws.
     */
    external fun hashFd(algorithms: Array<String>, fd: Int, listener: ProgressListener?): Array<String>

    /** True if the two hashes are equal after trimming, lowercasing and removing separators. */
    external fun compare(a: String, b: String): Boolean

    external fun isValidHex(s: String): Boolean

    external fun normalizeHash(s: String): String

    /** Algorithm names a hash of this length could belong to, most likely first; empty if not hex. */
    external fun detectAlgorithms(hash: String): Array<String>

    /**
     * Find [fileName]'s entry in the text of a checksum file (`SHA256SUMS`, `*.md5`, ...).
     * Returns `[]` when there is none, otherwise `[hash, algorithmName]`
     * (the name is empty if it cannot be determined).
     */
    external fun lookupChecksum(checksumFileText: String, fileName: String): Array<String>

    /** Flattened `[hash, fileName, algorithmName, ...]` triples; empty strings mean "not given". */
    external fun parseChecksumFile(text: String): Array<String>
}
