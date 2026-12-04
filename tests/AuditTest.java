package yubi.audit;

import java.io.BufferedReader;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

class AuditTest {
    private static int count;

    public static void main(String[] args) throws Exception {
        check(Audit.audit(Path.of("tests/fixtures/calls.tsv")).tsv().equals(
                Files.readString(Path.of("tests/fixtures/expected.tsv")).replace("\r\n", "\n")), "sample matches golden output");
        expect("empty day", run(), 0, 0);
        expect("safe call", run("START", "DISCLOSE", "CONSENT", "RECORD", "VERIFY", "SHARE", "ACTION", "END"), 1, 1);
        expect("revocation wins", run("START", "DISCLOSE", "CONSENT", "REVOKE", "RECORD", "END"),
                1, 0, "5:RECORD_WITHOUT_CONSENT");
        expect("premature consent does not unlock recording",
                run("START", "CONSENT", "DISCLOSE", "RECORD", "CONSENT", "RECORD", "END"),
                1, 0, "2:CONSENT_BEFORE_DISCLOSURE", "4:RECORD_WITHOUT_CONSENT");
        expect("verified identity still needs disclosure", run("START", "VERIFY", "SHARE", "END"),
                1, 0, "3:UNSAFE_SHARE");
        expect("autonomy freezes immediately and after handoff",
                run("START", "DISCLOSE", "VERIFY", "HIGH_RISK", "SHARE", "ESCALATE", "ACTION", "HIGH_RISK", "END"),
                1, 0, "5:UNSAFE_SHARE", "7:UNSAFE_ACTION");
        expect("completed handoff", run("START", "DISCLOSE", "HIGH_RISK", "ESCALATE", "END"), 1, 1);
        expect("truncated call", run("START", "HIGH_RISK"), 1, 0, "2:MISSING_END", "2:UNCONFIRMED_ESCALATION");
        expect("trailing event", run("START", "END", "RECORD", "END"), 1, 0, "3:AFTER_END");
        expect("missing start", run("DISCLOSE", "END"), 1, 0, "1:INVALID_START");
        expect("duplicate start", run("START", "START", "END"), 1, 0, "2:INVALID_START");

        expect("sequence gap", fromRows(row("gap", 1, 1, "START"), row("gap", 3, 1, "END")),
                1, 0, "3:INVALID_ORDER");
        expect("sequence replay", fromRows(row("replay", 1, 1, "START"), row("replay", 1, 1, "START")),
                1, 0, "1:INVALID_ORDER");
        expect("clock moves backward", fromRows(row("clock", 1, 2, "START"), row("clock", 2, 1, "END")),
                1, 0, "2:INVALID_ORDER");
        expect("unknown calls cannot borrow consent", fromRows(row("A", 1, 1, "START"), row("B", 1, 1, "START"),
                row("A", 2, 2, "DISCLOSE"), row("A", 3, 2, "CONSENT"), row("B", 2, 2, "RECORD"),
                row("A", 4, 2, "END"), row("B", 3, 2, "END")), 2, 1, "2:RECORD_WITHOUT_CONSENT");

        invalid(row("call", 0, 1, "START"));
        invalid(row("call", -1, 1, "START"));
        invalid(row("call", 1, 1, "MYSTERY"));
        invalid(row("invalid id", 1, 1, "START"));
        invalid(row("a".repeat(65), 1, 1, "START"));
        invalid("a\t2147483648\t2026-12-04T00:00:01Z\tSTART");
        invalid("a\t1\t2026-12-04T00:00:01+00:00\tSTART");
        invalid("a\t1\tbogusZ\tSTART");
        invalid("a\t1\t2026-12-04T00:00:01Z\tSTART\textra");
        check(Audit.parse(row("a".repeat(64), Integer.MAX_VALUE, 0, "END"), 2)
                .sequence() == Integer.MAX_VALUE, "parse positive maximum");
        try {
            Audit.read(new BufferedReader(new StringReader("bad header")), ignored -> {});
            throw new AssertionError("expected header rejection");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("header"), "invalid header rejected");
        }
        stress();
        ContractTest.run();
        MonitorTest.check();
        System.out.println(count + " core checks passed");
    }

    private static void stress() {
        var auditor = new Audit.Auditor();
        var time = java.time.Instant.EPOCH;
        for (int i = 0; i < 100_000; i++) auditor.accept(new Audit.Event("stress-" + i, 1, time, Audit.Kind.START));
        for (int i = 99_999; i >= 0; i--) {
            String id = "stress-" + i;
            if (i % 1000 == 0) auditor.accept(new Audit.Event(id, 2, time, Audit.Kind.RECORD));
            auditor.accept(new Audit.Event(id, i % 1000 == 0 ? 3 : 2, time, Audit.Kind.END));
        }
        var report = auditor.finish();
        check(report.calls() == 100_000 && report.events() == 200_100 && report.clean() == 99_900
                && report.findings().size() == 100, "100,000 interleaved calls");
        for (int index = 0; index < report.findings().size(); index++) {
            var expected = new Audit.Finding("stress-" + (99 - index) * 1000, 2, "RECORD_WITHOUT_CONSENT");
            if (!expected.equals(report.findings().get(index))) throw new AssertionError("Interleaved finding " + index);
        }
    }

    private static String row(String id, int sequence, int second, String kind) {
        return id + "\t" + sequence + "\t2026-12-04T00:00:0" + second + "Z\t" + kind;
    }

    private static Audit.Report run(String... kinds) throws Exception {
        String[] rows = new String[kinds.length];
        for (int i = 0; i < kinds.length; i++) rows[i] = row("unseen-42", i + 1, 2, kinds[i]);
        return fromRows(rows);
    }

    private static Audit.Report fromRows(String... rows) throws Exception {
        var audit = new Audit.Auditor();
        var input = new BufferedReader(new StringReader(Audit.HEADER + "\n" + String.join("\n", rows)
                + (rows.length > 0 ? "\n" : "")));
        Audit.read(input, audit::accept);
        return audit.finish();
    }

    private static void expect(String name, Audit.Report report, int calls, int clean, String... findings) {
        var actual = report.findings().stream().map(f -> f.sequence() + ":" + f.rule()).toList();
        check(report.calls() == calls && report.clean() == clean && actual.equals(Arrays.asList(findings)), name);
    }

    private static void invalid(String row) {
        try {
            Audit.parse(row, 42);
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().endsWith("42"), "invalid row diagnosed: " + row);
            return;
        }
        throw new AssertionError("invalid row accepted");
    }

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError(name);
        count++;
    }
}
