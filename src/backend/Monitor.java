package yubi.audit;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.util.HexFormat;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;

final class Monitor {
    static final Path DEFAULT_ROOT = Path.of("src", "audit-data");
    static final String POLICY = "voice-v2";
    final Path root, inbox, reports, archive, rejected;

    Monitor(Path directory) throws IOException {
        root = Files.createDirectories(directory);
        inbox = Files.createDirectories(root.resolve("inbox"));
        reports = Files.createDirectories(root.resolve("reports").resolve(POLICY));
        archive = Files.createDirectories(root.resolve("archive"));
        rejected = Files.createDirectories(root.resolve("rejected").resolve(POLICY));
    }

    static String fingerprint(Path input) throws Exception {
        var digest = MessageDigest.getInstance("SHA-256");
        try (var stream = new DigestInputStream(Files.newInputStream(input), digest)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    static void publish(Path target, String content) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), ".writing-", ".tmp");
        try {
            Files.writeString(temporary, content);
            Files.move(temporary, target, ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    void process(Path input) throws Exception {
        String id = fingerprint(input);
        Path report = reports.resolve(id + ".tsv");
        Path error = rejected.resolve(id + ".txt");
        Path destination = archive.resolve(id + ".tsv");
        if (!published(report) && !published(error)) {
            try {
                publish(report, Audit.audit(input).tsv());
            } catch (IllegalArgumentException invalid) {
                publish(error, invalid.getMessage() + "\n");
            }
        }
        if (Files.exists(error)) destination = rejected.resolve(id + ".tsv");
        // A retry after report publication reuses the report before retiring the input.
        if (published(destination)) Files.delete(input);
        else Files.move(input, destination, ATOMIC_MOVE);
        System.out.println((Files.exists(error) ? "Rejected " : "Audited ") + id);
    }

    private static boolean published(Path path) throws IOException {
        if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return true;
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return false;
        throw new IOException("Expected a regular completed artifact at " + path);
    }

    FileChannel lockChannel() throws IOException {
        return FileChannel.open(root.resolve("worker.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    void scan() throws Exception {
        try (var entries = Files.newDirectoryStream(inbox, "*.tsv")) {
            for (Path input : entries) {
                if (Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS)) process(input);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        boolean once = args.length > 0 && args[0].equals("--once");
        var monitor = new Monitor(args.length > (once ? 1 : 0)
                ? Path.of(args[once ? 1 : 0]) : DEFAULT_ROOT);
        try (var channel = monitor.lockChannel();
             var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Another worker owns this audit directory");
            System.out.println("Watching " + monitor.inbox.toAbsolutePath());
            do {
                monitor.scan();
                if (!once) Thread.sleep(2000);
            } while (!once);
        }
    }
}
