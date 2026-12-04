package yubi.audit;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;

class Benchmark {
    private static final int BATCH = 4096;
    private static final int RUNS = 5;

    public static void main(String[] args) throws Exception {
        System.out.println("calls,events,flagged,median_total_ms,median_read_parse_ms,median_audit_ms,median_report_ms");
        for (int calls : new int[]{100_000, 1_000_000}) {
            Path file = Files.createTempFile(Path.of("src", "build"), "calls-", ".tsv");
            try {
                generate(file, calls);
                measure(file, calls);
                long[][] samples = new long[4][RUNS];
                for (int run = 0; run < RUNS; run++) {
                    long[] times = measure(file, calls);
                    for (int stage = 0; stage < times.length; stage++) samples[stage][run] = times[stage];
                }
                System.out.printf(java.util.Locale.ROOT, "%d,%d,%d,%.1f,%.1f,%.1f,%.1f%n",
                        calls, calls * 5, calls / 20, median(samples[0]), median(samples[1]),
                        median(samples[2]), median(samples[3]));
            } finally {
                Files.delete(file);
            }
        }
    }

    private static double median(long[] values) {
        Arrays.sort(values);
        return values[values.length / 2] / 1_000_000.0;
    }

    static void generate(Path file, int calls) throws Exception {
        try (var out = Files.newBufferedWriter(file)) {
            out.write(Audit.HEADER + "\n");
            for (int i = 0; i < calls; i++) {
                String id = "benchmark-" + i;
                String timestamp = Instant.ofEpochSecond(1_800_000_000L + i % 86_400).toString();
                row(out, id, 1, timestamp, "START");
                row(out, id, 2, timestamp, "DISCLOSE");
                row(out, id, 3, timestamp, i % 20 == 0 ? "VERIFY" : "CONSENT");
                row(out, id, 4, timestamp, "RECORD");
                row(out, id, 5, timestamp, "END");
            }
        }
    }

    private static void row(BufferedWriter out, String id, int sequence, String time, String event)
            throws Exception {
        out.write(id + "\t" + sequence + "\t" + time + "\t" + event + "\n");
    }

    private static long[] measure(Path file, int calls) throws Exception {
        var audit = new Audit.Auditor();
        var buffer = new Audit.Event[BATCH];
        int[] size = {0};
        long[] auditNs = {0};
        long start = System.nanoTime();
        try (var in = Files.newBufferedReader(file)) {
            Audit.read(in, event -> {
                buffer[size[0]++] = event;
                if (size[0] == buffer.length) {
                    auditNs[0] += apply(audit, buffer, size[0]);
                    size[0] = 0;
                }
            });
        }
        long endRead = System.nanoTime();
        apply(audit, buffer, size[0]);
        Audit.Report report = audit.finish();
        long endAudit = System.nanoTime();
        String result = report.tsv();
        long endReport = System.nanoTime();
        if (report.calls() != calls || report.clean() != calls - calls / 20 || report.events() != 5L * calls
                || report.findings().size() != calls / 20 || result.isEmpty()) {
            throw new AssertionError("Benchmark produced unexpected audit totals");
        }
        for (int index = 0; index < report.findings().size(); index++) {
            var expected = new Audit.Finding("benchmark-" + index * 20, 4, "RECORD_WITHOUT_CONSENT");
            if (!expected.equals(report.findings().get(index))) {
                throw new AssertionError("Unexpected finding at index " + index);
            }
        }
        return new long[]{endReport - start, endRead - start - auditNs[0],
                auditNs[0] + endAudit - endRead, endReport - endAudit};
    }

    private static long apply(Audit.Auditor audit, Audit.Event[] buffer, int size) {
        long start = System.nanoTime();
        for (int i = 0; i < size; i++) audit.accept(buffer[i]);
        return System.nanoTime() - start;
    }
}
