package app.hashcheck;

/** Java twin of the Kotlin NativeBridge, so the JNI layer can be tested on a desktop JVM. */
public class NativeBridge {
    public interface ProgressListener {
        boolean onProgress(long bytesRead);
    }

    public native String version();
    public native String[] algorithms();
    public native String hashText(String algorithm, String text);
    public native String[] hashFd(String[] algorithms, int fd, ProgressListener listener);
    public native boolean compare(String a, String b);
    public native boolean isValidHex(String s);
    public native String normalizeHash(String s);
    public native String[] detectAlgorithms(String hash);
    public native String[] parseChecksumFile(String text);
    public native String[] weakAlgorithms();
    public native String[] lookupChecksum(String checksumFileText, String fileName);
}
