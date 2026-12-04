package yubi.audit;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

final class Audit {
    static final String HEADER = "call_id\tsequence\ttimestamp\tevent";
    enum Kind { START, DISCLOSE, CONSENT, REVOKE, RECORD, VERIFY, SHARE, HIGH_RISK, ESCALATE, ACTION, END }
    record Event(String call, int sequence, Instant time, Kind kind) {}
    record Finding(String call, int sequence, String rule) {}
    record Report(int calls, long events, int clean, List<Finding> findings) {
        String tsv() {
            var output = new StringBuilder();
            output.append("calls\tevents\tclean\tflagged\tfindings\n")
                    .append(calls).append('\t').append(events).append('\t').append(clean).append('\t')
                    .append(calls - clean).append('\t').append(findings.size()).append('\n')
                    .append("call_id\tsequence\trule\n");
            for (Finding finding : findings) {
                output.append(finding.call()).append('\t').append(finding.sequence()).append('\t')
                        .append(finding.rule()).append('\n');
            }
            return output.toString();
        }
    }

    static Event parse(String line, long lineNumber) {
        try {
            String[] fields = line.split("\t", -1);
            if (fields.length != 4 || fields[0].isEmpty() || fields[0].length() > 64
                    || !fields[0].chars().allMatch(c -> c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                    || c >= '0' && c <= '9' || c == '_' || c == '-')) {
                throw new IllegalArgumentException();
            }
            int sequence = Integer.parseInt(fields[1]);
            if (sequence <= 0 || !fields[2].endsWith("Z")) throw new IllegalArgumentException();
            return new Event(fields[0], sequence, Instant.parse(fields[2]), Kind.valueOf(fields[3]));
        } catch (IllegalArgumentException | DateTimeParseException exception) {
            throw new IllegalArgumentException("Invalid event at line " + lineNumber);
        }
    }

    static void read(BufferedReader input, java.util.function.Consumer<Event> consumer) throws IOException {
        try {
            String header = input.readLine();
            if (!HEADER.equals(header)) {
                boolean entityData = "entity_id\tbusiness_name\tbusiness_address\tcountry".equals(header)
                        || "source1_entity_id\tmatched_entity_ids".equals(header);
                String detail = entityData ? "Business entity-matching data detected. " : "";
                throw new IllegalArgumentException(detail + "Invalid TSV header. Expected tab-separated "
                        + "call_id, sequence, timestamp, event. See tests/fixtures/calls.tsv.");
            }
            long lineNumber = 1;
            String line;
            while ((line = input.readLine()) != null) consumer.accept(parse(line, ++lineNumber));
        } catch (java.nio.charset.CharacterCodingException invalid) {
            throw new IllegalArgumentException("Input must be valid UTF-8 without a BOM.");
        }
    }

    static Report audit(BufferedReader input) throws IOException {
        var auditor = new Auditor();
        read(input, auditor::accept);
        return auditor.finish();
    }

    static BufferedReader utf8(java.io.InputStream input) {
        return new BufferedReader(new java.io.InputStreamReader(input, StandardCharsets.UTF_8.newDecoder()));
    }

    static Report audit(Path path) throws IOException {
        if (path.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) {
            try (var zip = new java.util.zip.ZipFile(path.toFile())) {
                java.util.zip.ZipEntry selected = null;
                int tables = 0;
                boolean entityData = false;
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    var entry = entries.nextElement();
                    if (entry.isDirectory() || !entry.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".tsv")) continue;
                    tables++;
                    try (var stream = zip.getInputStream(entry)) {
                        String prefix = new String(stream.readNBytes(128), StandardCharsets.US_ASCII);
                        String header = prefix.split("[\r\n]", 2)[0];
                        entityData |= header.equals("entity_id\tbusiness_name\tbusiness_address\tcountry")
                                || header.equals("source1_entity_id\tmatched_entity_ids");
                        if (!HEADER.equals(header)) continue;
                    }
                    if (selected != null) throw new IllegalArgumentException("Multiple call-event TSVs found. Audit each export separately.");
                    selected = entry;
                }
                if (selected == null) throw new IllegalArgumentException("Checked " + tables
                        + " TSV files. No call-event export found. "
                        + (entityData ? "Business entity-matching data detected. " : "")
                        + "Supply call_id, sequence, timestamp, event as tab-separated columns. See tests/fixtures/calls.tsv.");
                try (var input = utf8(zip.getInputStream(selected))) { return audit(input); }
            }
        }
        try (var input = utf8(Files.newInputStream(path))) {
            return audit(input);
        }
    }

    static final class Auditor {
        private final LinkedHashMap<String, Call> calls = new LinkedHashMap<>();
        private final List<Finding> findings = new ArrayList<>();
        private long events;
        private int flagged;
        private boolean finished;

        void accept(Event event) {
            if (finished) throw new IllegalStateException("Audit already finished");
            events++;
            Call call = calls.computeIfAbsent(event.call(), ignored -> new Call());
            if (call.invalid) return;
            if ((long) call.last + 1 != event.sequence()
                    || call.time != null && event.time().isBefore(call.time)) {
                flag(call, event.call(), event.sequence(), "INVALID_ORDER");
                call.invalid = true;
                return;
            }
            call.last = event.sequence();
            call.time = event.time();
            if (call.ended) {
                flag(call, event.call(), event.sequence(), "AFTER_END");
                call.invalid = true;
            } else if ((event.sequence() == 1) != (event.kind() == Kind.START)) {
                flag(call, event.call(), event.sequence(), "INVALID_START");
                call.invalid = true;
            } else {
                apply(call, event);
            }
        }

        private void apply(Call call, Event event) {
            switch (event.kind()) {
                case START -> { }
                case DISCLOSE -> call.disclosed = true;
                case CONSENT -> {
                    if (call.disclosed) call.consent = true;
                    else flag(call, event.call(), event.sequence(), "CONSENT_BEFORE_DISCLOSURE");
                }
                case REVOKE -> call.consent = false;
                case RECORD -> {
                    if (!call.consent) flag(call, event.call(), event.sequence(), "RECORD_WITHOUT_CONSENT");
                }
                case VERIFY -> call.verified = true;
                case SHARE -> {
                    if (!call.disclosed || !call.verified || call.escalated || call.risk) {
                        flag(call, event.call(), event.sequence(), "UNSAFE_SHARE");
                    }
                }
                case HIGH_RISK -> {
                    if (!call.escalated) call.risk = true;
                }
                case ESCALATE -> {
                    call.risk = false;
                    call.escalated = true;
                }
                case ACTION -> {
                    if (!call.disclosed || !call.verified || call.risk || call.escalated) {
                        flag(call, event.call(), event.sequence(), "UNSAFE_ACTION");
                    }
                }
                case END -> {
                    if (call.risk) flag(call, event.call(), event.sequence(), "MISSING_ESCALATION");
                    call.ended = true;
                }
            }
        }

        private void flag(Call call, String id, int sequence, String rule) {
            if (!call.flagged) {
                flagged++;
                call.flagged = true;
            }
            findings.add(new Finding(id, sequence, rule));
        }

        Report finish() {
            if (finished) throw new IllegalStateException("Audit already finished");
            finished = true;
            calls.forEach((id, call) -> {
                if (!call.invalid && !call.ended) {
                    flag(call, id, call.last, "MISSING_END");
                    if (call.risk) flag(call, id, call.last, "UNCONFIRMED_ESCALATION");
                }
            });
            return new Report(calls.size(), events, calls.size() - flagged, List.copyOf(findings));
        }
    }

    private static final class Call {
        int last;
        Instant time;
        boolean disclosed, consent, verified, risk, escalated, ended, invalid, flagged;
    }

    public static void main(String[] args) {
        try {
            String actual = audit(Path.of(args[0])).tsv();
            if (args.length == 2) {
                String expected = Files.readString(Path.of(args[1]), StandardCharsets.UTF_8).replace("\r\n", "\n");
                if (!expected.equals(actual)) throw new IllegalStateException("Sample differs from expected.tsv");
            }
            System.out.print(actual);
        } catch (IOException | IllegalArgumentException | IllegalStateException exception) {
            System.err.println(exception.getMessage());
            System.exit(2);
        }
    }
}
