import java.nio.file.*;
import java.util.Comparator;

class MonitorTest {
    static void check() throws Exception {
        Path root = Files.createTempDirectory(Path.of("build"), "monitor-test-");
        try {
            Monitor worker = new Monitor(root);
            Path sample = Path.of("samples/calls.tsv");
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
            var written = Files.getLastModifiedTime(report);
            Files.copy(sample, worker.inbox.resolve("retry.tsv"));
            new Monitor(root).scan();
            if (!written.equals(Files.getLastModifiedTime(report)) || Files.exists(worker.inbox.resolve("retry.tsv")))
                throw new AssertionError("Retry changed report or remained queued");
            Path daily = worker.inbox.resolve("daily.tsv");
            Benchmark.generate(daily, 100_000);
            String dailyId = Monitor.fingerprint(daily);
            long start = System.nanoTime();
            worker.scan();
            var lines = Files.readAllLines(worker.reports.resolve(dailyId + ".tsv"));
            if (!lines.get(1).equals("100000\t500000\t95000\t5000\t5000") || lines.size() != 5003)
                throw new AssertionError("Daily report incomplete");
            System.out.printf("Durable daily run: 100,000 calls, 500,000 events, 5,000 findings in %.3f s%n",
                    (System.nanoTime()-start)/1e9);
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }
}
