package app.hashcheck;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileDescriptor;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.zip.CRC32;

public class HostTest {
    static int failures = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** Raw fd number of a stream (needs --add-opens java.base/java.io=ALL-UNNAMED). */
    static int fdOf(FileInputStream in) throws Exception {
        FileDescriptor d = in.getFD();
        Field f = FileDescriptor.class.getDeclaredField("fd");
        f.setAccessible(true);
        return f.getInt(d);
    }

    static boolean fdOpen(int fd) {
        return Files.exists(Path.of("/proc/self/fd/" + fd));
    }

    public static void main(String[] args) throws Exception {
        System.load(new File(args[0]).getAbsolutePath());
        NativeBridge nb = new NativeBridge();

        check(nb.version().matches("\\d+\\.\\d+\\.\\d+"), "version " + nb.version());
        check(Arrays.asList(nb.algorithms()).equals(List.of(
                "MD5", "SHA-1", "SHA-224", "SHA-256", "SHA-384", "SHA-512",
                "CRC-32", "SHA3-224", "SHA3-256", "SHA3-384", "SHA3-512", "BLAKE2b", "BLAKE3",
                "FNV-1A-32", "FNV-1A-64", "FNV-1A-128", "FNV-1A-256", "FNV-1A-512",
                "FNV-1A-1024")), "algorithms list");

        // text
        check(nb.hashText("SHA-256", "abc").equals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"), "hashText sha-256 abc");
        check(nb.hashText("md5", "é").equals(hex(MessageDigest.getInstance("MD5").digest("é".getBytes("UTF-8")))),
                "hashText unicode is UTF-8");
        check(nb.hashText("SHA-1", "😀 emoji").equals(
                hex(MessageDigest.getInstance("SHA-1").digest("😀 emoji".getBytes("UTF-8")))), "hashText non-BMP char");

        // file via fd, against the JDK's own implementations
        Path big = Files.createTempFile("hashcheck-host", ".bin");
        try {
            byte[] data = new byte[20_000_000];
            new Random(42).nextBytes(data);
            Files.write(big, data);
            CRC32 crc = new CRC32();
            crc.update(data);

            List<Long> seen = new ArrayList<>();
            FileInputStream in = new FileInputStream(big.toFile());
            int fd = fdOf(in);
            String[] out = nb.hashFd(new String[]{"SHA-256", "MD5", "CRC-32", "BLAKE3"}, fd, n -> { seen.add(n); return true; });
            // Look right away: any stream opened later can be handed the same fd number again.
            check(!fdOpen(fd), "descriptor closed by native side after success");
            check(out.length == 4, "hashFd returns one digest per algorithm");
            check(out[0].equals(hex(MessageDigest.getInstance("SHA-256").digest(data))), "hashFd sha-256 matches JDK");
            check(out[1].equals(hex(MessageDigest.getInstance("MD5").digest(data))), "hashFd md5 matches JDK");
            check(out[2].equals(String.format("%08x", crc.getValue())), "hashFd crc-32 matches JDK");
            FileInputStream again = new FileInputStream(big.toFile());
            check(out[3].equals(nb.hashFd(new String[]{"BLAKE3"}, fdOf(again), null)[0]),
                    "hashFd blake3 single-algorithm run agrees, null listener ok");
            check(seen.size() > 5 && seen.size() < 200, "progress throttled (" + seen.size() + " callbacks for 20 MB)");
            boolean increasing = true;
            for (int i = 1; i < seen.size(); i++) if (seen.get(i) <= seen.get(i - 1)) increasing = false;
            check(increasing && seen.get(seen.size() - 1) <= data.length, "progress is increasing and bounded");

            // cancellation
            in = new FileInputStream(big.toFile());
            fd = fdOf(in);
            try {
                nb.hashFd(new String[]{"SHA-256"}, fd, n -> false);
                check(false, "cancel throws");
            } catch (CancellationException e) {
                check(true, "cancel throws CancellationException");
            }
            check(!fdOpen(fd), "descriptor closed after cancel");

            // exception thrown by the listener propagates unchanged
            in = new FileInputStream(big.toFile());
            fd = fdOf(in);
            try {
                nb.hashFd(new String[]{"SHA-256"}, fd, n -> { throw new IllegalStateException("boom"); });
                check(false, "listener exception propagates");
            } catch (IllegalStateException e) {
                check("boom".equals(e.getMessage()), "listener exception propagates");
            }
            check(!fdOpen(fd), "descriptor closed after listener exception");

            // bad algorithm name: descriptor must still be closed
            in = new FileInputStream(big.toFile());
            fd = fdOf(in);
            try {
                nb.hashFd(new String[]{"SHA-999"}, fd, null);
                check(false, "bad algorithm throws");
            } catch (RuntimeException e) {
                check(e.getMessage().contains("SHA-999"), "bad algorithm throws RuntimeException: " + e.getMessage());
            }
            check(!fdOpen(fd), "descriptor closed after bad algorithm");
        } finally {
            Files.deleteIfExists(big);
        }

        // invalid inputs
        try { nb.hashFd(new String[]{"MD5"}, -1, null); check(false, "negative fd throws"); }
        catch (RuntimeException e) { check(true, "negative fd throws: " + e.getMessage()); }
        try { nb.hashFd(new String[]{}, 0, null); check(false, "empty algorithm list throws"); }
        catch (RuntimeException e) { check(true, "empty algorithm list throws"); }
        try { nb.hashText("nope", "x"); check(false, "unknown algorithm throws"); }
        catch (RuntimeException e) { check(true, "hashText unknown algorithm throws"); }
        try { nb.hashText("MD5", null); check(false, "null text throws"); }
        catch (RuntimeException e) { check(true, "hashText null text throws instead of crashing the JVM"); }

        // compare / validate / detect
        String h = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        check(nb.compare(h, "  " + h.toUpperCase() + "\n"), "compare ignores case and whitespace");
        check(!nb.compare(h, h.substring(0, 63) + "0"), "compare detects a one-character difference");
        check(nb.isValidHex("abcd") && !nb.isValidHex("xyz") && !nb.isValidHex(""), "isValidHex");
        check(nb.normalizeHash("AB:cd:EF").equals("abcdef"), "normalizeHash");
        check(Arrays.asList(nb.detectAlgorithms(h)).equals(List.of("SHA-256", "SHA3-256", "BLAKE3", "FNV-1A-256")), "detect 64 hex chars");
        check(Arrays.asList(nb.detectAlgorithms("d41d8cd98f00b204e9800998ecf8427e")).equals(List.of("MD5", "FNV-1A-128")), "detect md5");
        check(nb.detectAlgorithms("not hex").length == 0, "detect non-hex gives empty array");

        // checksum file parsing
        String sums = h + "  abc.txt\nSHA3-256 (x y.bin) = " + h + "\n";
        String[] p = nb.parseChecksumFile(sums);
        check(p.length == 6 && p[0].equals(h) && p[1].equals("abc.txt") && p[2].isEmpty()
                && p[4].equals("x y.bin") && p[5].equals("SHA3-256"), "parseChecksumFile triples");
        check(nb.parseChecksumFile("garbage").length == 0, "parseChecksumFile garbage -> empty");

        check(Arrays.asList(nb.weakAlgorithms()).equals(List.of(
                "MD5", "SHA-1", "CRC-32", "FNV-1A-32", "FNV-1A-64", "FNV-1A-128", "FNV-1A-256",
                "FNV-1A-512", "FNV-1A-1024")), "weakAlgorithms");
        String[] hit = nb.lookupChecksum(sums, "/sdcard/Download/ABC.TXT");
        check(hit.length == 2 && hit[0].equals(h) && hit[1].equals("SHA-256"), "lookupChecksum finds by base name, guesses algorithm");
        hit = nb.lookupChecksum(sums, "x y.bin");
        check(hit.length == 2 && hit[1].equals("SHA3-256"), "lookupChecksum uses the algorithm named in BSD-style files");
        check(nb.lookupChecksum(sums, "missing.iso").length == 0, "lookupChecksum returns empty when there is no entry");

        System.out.println(failures == 0 ? "\nALL PASSED" : "\n" + failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
