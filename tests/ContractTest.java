package yubi.audit;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

class ContractTest {
    static final String HEADER = "call_id\tsequence\ttimestamp\tevent";
    static final String TIME = "2026-12-04T00:00:00Z";
    static final String EMPTY = "calls\tevents\tclean\tflagged\tfindings\n0\t0\t0\t0\t0\ncall_id\tsequence\trule\n";

    static void run() throws Exception {
        String two = HEADER + "\n" + row("a".repeat(64), 1, "START") + "\n" + row("a".repeat(64), 2, "END");
        require(read(HEADER).tsv().equals(EMPTY), "header-only accepted without final newline");
        require(read(two).clean() == 1 && read(two.replace("\n", "\r\n")).clean() == 1, "LF, CRLF, max ID, no final newline");
        reject(new byte[0], "header");
        reject(("\ufeff" + two).getBytes(StandardCharsets.UTF_8), "header");
        reject(new byte[]{(byte) 0xc3, 0x28}, "valid UTF-8");
        for (String bad : List.of("", "a\t1\t" + TIME, row("a", 1, "EN"), row("a", 1, "END") + "\tmore")) {
            reject((HEADER + "\n" + bad + "\n").getBytes(StandardCharsets.UTF_8), "line 2");
        }

        String malformedCall = HEADER + "\n" + String.join("\n", row("bad", 1, "START"),
                row("good", 1, "START"), row("bad", 3, "DISCLOSE"), row("bad", 2, "RECORD"),
                row("good", 2, "END"), row("bad", 4, "END"));
        var isolated = read(malformedCall);
        require(isolated.events() == 6 && isolated.clean() == 1 && isolated.findings()
                .equals(List.of(new Audit.Finding("bad", 3, "INVALID_ORDER"))), "skip later events for one broken call");
        var first = read(HEADER + "\n" + row("split", 1, "START"));
        var second = read(HEADER + "\n" + row("split", 2, "END"));
        require(first.findings().getFirst().rule().equals("MISSING_END") &&
                second.findings().getFirst().rule().equals("INVALID_ORDER"), "split exports remain separate");
        require(read(HEADER + "\n" + row("back", 1, "START") + "\n" + row("back", 2, "DISCLOSE")
                + "\n" + row("back", 1, "END")).findings().equals(List.of(new Audit.Finding("back", 1, "INVALID_ORDER"))),
                "reversed sequence");
        require(read(HEADER + "\n" + row("isolated", 1, "START") + "\n" + row("other", 1, "START") + "\n"
                + row("isolated", 2, "VERIFY") + "\n" + row("other", 2, "DISCLOSE") + "\n" + row("other", 3, "SHARE")
                + "\n" + row("other", 4, "END") + "\n" + row("isolated", 3, "END")).findings()
                .equals(List.of(new Audit.Finding("other", 3, "UNSAFE_SHARE"))), "identity cannot leak across calls");
        require(read(HEADER + "\n" + row("risk", 1, "START") + "\n" + row("risk", 2, "HIGH_RISK")
                + "\n" + row("risk", 3, "HIGH_RISK") + "\n" + row("risk", 4, "END")).findings()
                .equals(List.of(new Audit.Finding("risk", 4, "MISSING_ESCALATION"))), "repeated unresolved risk");

        for (long seed = 2026120400L; seed < 2026120912L; seed++) {
            var random = new Random(seed);
            var events = new ArrayList<>(List.of("START"));
            var choices = List.of("DISCLOSE", "CONSENT", "REVOKE", "RECORD", "VERIFY", "SHARE",
                    "HIGH_RISK", "ESCALATE", "ACTION");
            int steps = 1 + random.nextInt(80);
            for (int i = 0; i < steps; i++) events.add(choices.get(random.nextInt(choices.size())));
            events.add("END");
            var expected = reference(events);
            var data = new StringBuilder(HEADER);
            for (int i = 0; i < events.size(); i++) data.append('\n').append(row("generated", i + 1, events.get(i)));
            var actual = read(data.toString());
            require(actual.events() == events.size() && actual.findings().equals(expected)
                    && actual.clean() == (expected.isEmpty() ? 1 : 0), "seed " + seed);
        }

        longCall(false);
        longCall(true);
        System.out.println("Contract: input, isolation, split, reversed sequence, repeated risk, 512 seeded traces and two 100k-event long calls passed");
    }

    // Recompute permission from the entire prefix to keep the oracle independent of the production state machine.
    private static List<Audit.Finding> reference(List<String> trace) {
        var findings = new ArrayList<Audit.Finding>();
        for (int i = 1; i < trace.size(); i++) {
            var history = trace.subList(0, i);
            int disclosure = history.indexOf("DISCLOSE");
            boolean authorized = disclosure >= 0 && history.contains("VERIFY")
                    && !history.contains("HIGH_RISK") && !history.contains("ESCALATE");
            boolean consent = disclosure >= 0 && history.lastIndexOf("CONSENT") > disclosure
                    && history.lastIndexOf("CONSENT") > history.lastIndexOf("REVOKE");
            String rule = switch (trace.get(i)) {
                case "CONSENT" -> disclosure < 0 ? "CONSENT_BEFORE_DISCLOSURE" : null;
                case "RECORD" -> consent ? null : "RECORD_WITHOUT_CONSENT";
                case "SHARE" -> authorized ? null : "UNSAFE_SHARE";
                case "ACTION" -> authorized ? null : "UNSAFE_ACTION";
                case "END" -> history.contains("HIGH_RISK") && !history.contains("ESCALATE") ? "MISSING_ESCALATION" : null;
                default -> null;
            };
            if (rule != null) findings.add(new Audit.Finding("generated", i + 1, rule));
        }
        return findings;
    }

    private static void longCall(boolean heavy) {
        var auditor = new Audit.Auditor();
        for (int i = 1; i <= 100_000; i++) {
            var kind = i == 1 ? Audit.Kind.START : i == 100_000 ? Audit.Kind.END
                    : heavy ? Audit.Kind.RECORD : Audit.Kind.DISCLOSE;
            auditor.accept(new Audit.Event("long", i, Instant.EPOCH, kind));
        }
        var report = auditor.finish();
        require(report.events() == 100_000 && report.clean() == (heavy ? 0 : 1)
                && report.findings().size() == (heavy ? 99_998 : 0), "long call, heavy=" + heavy);
        if (heavy) require(report.findings().getFirst().sequence() == 2
                && report.findings().getLast().sequence() == 99_999, "heavy finding boundaries");
    }

    static String row(String id, int seq, String event) {
        return id + "\t" + seq + "\t" + TIME + "\t" + event;
    }

    private static Audit.Report read(String text) throws Exception {
        try (var reader = Audit.utf8(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)))) {
            return Audit.audit(reader);
        }
    }

    private static void reject(byte[] data, String diagnostic) throws Exception {
        try (var reader = Audit.utf8(new ByteArrayInputStream(data))) {
            Audit.audit(reader);
            throw new AssertionError("expected rejection");
        } catch (IllegalArgumentException invalid) {
            require(invalid.getMessage().contains(diagnostic), invalid.getMessage());
        }
    }

    static void require(boolean condition, String check) {
        if (!condition) throw new AssertionError(check);
    }
}
