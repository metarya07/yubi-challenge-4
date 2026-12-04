package yubi.audit;

import java.nio.file.*;
import java.util.Comparator;

class MonitorTest {
    private static void competingWorker(Monitor worker) throws Exception {
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        Path javaExecutable = Path.of(System.getProperty("java.home"), "bin", executable);
        try (var channel = worker.lockChannel(); var lock = channel.lock()) {
            var child = new ProcessBuilder(javaExecutable.toString(), "-cp", System.getProperty("java.class.path"),
                    "yubi.audit.Monitor", "--once", worker.root.toString()).redirectErrorStream(true).start();
            if (!child.waitFor(10, java.util.concurrent.TimeUnit.SECONDS)) {
                child.destroyForcibly();
                throw new AssertionError("Competing worker did not stop");
            }
            String output = new String(child.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (child.exitValue() == 0 || !output.contains("Another worker owns this audit directory"))
                throw new AssertionError("Competing worker was not excluded: " + output);
        }
    }

    private static void simulatedStorageFailures(Monitor worker) throws Exception {
        String body = ContractTest.HEADER + "\n" + ContractTest.row("simulated", 1, "START")
                + "\n" + ContractTest.row("simulated", 2, "END") + "\n";
        Path input = Files.writeString(worker.inbox.resolve("simulated.tsv"), body);
        String id = Monitor.fingerprint(input);
        Path report = worker.reports.resolve(id + ".tsv");
        Path archive = worker.archive.resolve(id + ".tsv");
        // Simulate collisions portably by occupying each publication destination with a directory.
        Files.createDirectory(report);
        expectStorageFailure(worker, input);
        Files.delete(report);
        Files.createDirectory(archive);
        expectStorageFailure(worker, input);
        String saved = Files.readString(report);
        if (!saved.contains("1\t2\t1\t0\t0")) throw new AssertionError("Incorrect published report");
        Files.delete(archive);
        new Monitor(worker.root).scan();
        if (Files.exists(input) || !Files.readString(archive).equals(body) || !Files.readString(report).equals(saved))
            throw new AssertionError("Restart failed to retire input and preserve report");
    }

    private static void expectStorageFailure(Monitor worker, Path input) throws Exception {
        try {
            worker.scan();
            throw new AssertionError("Expected simulated storage failure");
        } catch (java.io.IOException expected) {
            if (!expected.getMessage().contains("regular completed artifact") || !Files.isRegularFile(input))
                throw new AssertionError("Storage failure lost the source input", expected);
        }
    }

    static void check() throws Exception {
        Path root = Files.createTempDirectory(Path.of("src", "build"), "monitor-test-");
        try {
            Monitor worker = new Monitor(root);
            Path sample = Path.of("tests/fixtures/calls.tsv");
            Path staged = worker.inbox.resolve("busy.part");
            Files.copy(sample, staged);
            worker.scan();
            if (!Files.exists(staged)) throw new AssertionError("Premature ingestion");
            Files.move(staged, worker.inbox.resolve("first.tsv"));
            Files.writeString(worker.inbox.resolve("bad.tsv"), "invalid\n");
            worker.scan();
            String id = Monitor.fingerprint(sample);
            Path report = worker.reports.resolve(id + ".tsv");
            if (!Files.readString(report).equals(Audit.audit(sample).tsv())) throw new AssertionError("Report mismatch");
            try (var files = Files.list(worker.rejected)) {
                if (files.count() != 2) throw new AssertionError("Missing quarantine evidence");
            }
            competingWorker(worker);
            simulatedStorageFailures(worker);
            var written = Files.getLastModifiedTime(report);
            Files.copy(sample, worker.inbox.resolve("retry.tsv"));
            new Monitor(root).scan();
            if (!written.equals(Files.getLastModifiedTime(report)) || Files.exists(worker.inbox.resolve("retry.tsv")))
                throw new AssertionError("Retry changed report or remained queued");
            Path changed = worker.inbox.resolve("first.tsv");
            Files.writeString(changed, ContractTest.HEADER + "\n");
            String changedId = Monitor.fingerprint(changed);
            worker.scan();
            if (!Files.readString(worker.reports.resolve(changedId + ".tsv")).equals(ContractTest.EMPTY))
                throw new AssertionError("Changed bytes at same filename ignored");
            Path invalidUtf8 = Files.write(worker.inbox.resolve("bad-utf8.tsv"), new byte[]{(byte) 0xff});
            String rejectedId = Monitor.fingerprint(invalidUtf8);
            worker.scan();
            if (!Files.readString(worker.rejected.resolve(rejectedId + ".txt")).contains("valid UTF-8"))
                throw new AssertionError("Missing encoding quarantine");
            Path daily = worker.inbox.resolve("daily.part");
            Benchmark.generate(daily, 100_000);
            String dailyId = Monitor.fingerprint(daily);
            long start = System.nanoTime();
            Files.move(daily, worker.inbox.resolve("daily.tsv"), StandardCopyOption.ATOMIC_MOVE);
            worker.scan();
            var elapsed = (System.nanoTime() - start) / 1e9;
            var lines = Files.readAllLines(worker.reports.resolve(dailyId + ".tsv"));
            if (!lines.get(1).equals("100000\t500000\t95000\t5000\t5000") || lines.size() != 5003)
                throw new AssertionError("Daily report incomplete");
            System.out.printf("Durable daily run: 100,000 calls, 500,000 events, 5,000 findings in %.3f s%n",
                    elapsed);
            System.out.println("Worker: staging, mixed input, encoding, changed filename contents, restart, lock and simulated storage failures passed");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
