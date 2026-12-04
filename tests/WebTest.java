package yubi.audit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;

class WebTest {
    @Test
    void auditReportsLimitsAndCors() throws Exception {
        Path root = Files.createTempDirectory("yubi-web-test-");
        try (var context = new SpringApplicationBuilder(AuditApplication.class).run(
                "--server.port=0", "--audit.data-directory=" + root, "--spring.main.banner-mode=off");
             var client = HttpClient.newHttpClient()) {
            int port = ((ServletWebServerApplicationContext) context).getWebServer().getPort();
            String base = "http://127.0.0.1:" + port + "/api";
            String expected = Files.readString(Path.of("tests/fixtures/expected.tsv")).replace("\r\n", "\n");
            byte[] sample = Files.readAllBytes(Path.of("tests/fixtures/calls.tsv"));
            expect(client, base + "/audit", sample, 200, expected);
            expect(client, base + "/audit", ContractTest.HEADER.getBytes(StandardCharsets.UTF_8), 200, ContractTest.EMPTY);
            expect(client, base + "/audit", new byte[]{(byte) 0xc3, 0x28}, 400, "Input must be valid UTF-8 without a BOM.");
            expect(client, base + "/audit", sample, 200, expected);
            expect(client, base + "/reports", null, 200, "");

            var worker = new Monitor(root);
            Path input = Files.write(worker.inbox.resolve("web.tsv"), sample);
            String id = Monitor.fingerprint(input);
            worker.scan();
            expect(client, base + "/reports", null, 200, id + ".tsv");
            expect(client, base + "/reports/" + id + ".tsv", null, 200, expected);
            expect(client, base + "/reports/" + "0".repeat(64) + ".tsv", null, 404, "Report unavailable.");
            expect(client, base + "/audit", null, 405, null);
            expect(client, base + "/sample.tsv", new byte[0], 405, null);
            expect(client, base + "/sample.tsv", null, 200, new String(sample, StandardCharsets.UTF_8));
            checkCors(client, base);

            for (int size : new int[]{AuditController.LIMIT - 1, AuditController.LIMIT, AuditController.LIMIT + 1}) {
                var large = largeExport(size);
                expect(client, base + "/audit", large.bytes(), size > AuditController.LIMIT ? 413 : 200,
                        size > AuditController.LIMIT ? "File exceeds 8 MiB." : ContractTest.EMPTY.replace(
                                "0\t0\t0\t0\t0", "1\t" + large.events() + "\t1\t0\t0"));
            }
            System.out.println("Spring HTTP: 14 contract checks and 3 CORS checks passed");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void checkCors(HttpClient client, String base) throws Exception {
        String origin = "http://localhost:5173";
        var preflight = HttpRequest.newBuilder(URI.create(base + "/audit"))
                .header("Origin", origin).header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Content-Type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()).build();
        var allowed = client.send(preflight, HttpResponse.BodyHandlers.ofString());
        ContractTest.require(allowed.statusCode() == 200
                && allowed.headers().firstValue("Access-Control-Allow-Origin").orElse("").equals(origin)
                && allowed.headers().firstValue("Access-Control-Allow-Methods").orElse("").contains("POST")
                && allowed.headers().firstValue("Access-Control-Allow-Headers").orElse("").equalsIgnoreCase("Content-Type"),
                "approved preflight");
        var get = HttpRequest.newBuilder(URI.create(base + "/sample.tsv")).header("Origin", origin).build();
        var response = client.send(get, HttpResponse.BodyHandlers.ofString());
        ContractTest.require(response.statusCode() == 200
                && response.headers().firstValue("Access-Control-Allow-Origin").orElse("").equals(origin),
                "approved cross-origin request");
        var forbidden = HttpRequest.newBuilder(URI.create(base + "/sample.tsv"))
                .header("Origin", "http://localhost:9999").build();
        var rejected = client.send(forbidden, HttpResponse.BodyHandlers.ofString());
        ContractTest.require(rejected.statusCode() == 403
                && rejected.headers().firstValue("Access-Control-Allow-Origin").isEmpty(), "rejected origin");
    }

    private record Upload(byte[] bytes, int events) {}

    private static Upload largeExport(int size) {
        String id = "x".repeat(64);
        StringBuilder text = new StringBuilder(size).append(ContractTest.HEADER).append('\n');
        int sequence = 1;
        text.append(ContractTest.row(id, sequence++, "START")).append('\n');
        String end = ContractTest.row(id, sequence, "END");
        String event = ContractTest.row(id, sequence, "DISCLOSE") + "\n";
        while (text.length() + event.length() + ContractTest.row(id, sequence + 1, "END").length() + 1 <= size) {
            text.append(event);
            end = ContractTest.row(id, ++sequence, "END");
            event = ContractTest.row(id, sequence, "DISCLOSE") + "\n";
        }
        text.append(end).append('\n');
        // CRLF is equivalent to LF and lets the fixture reach an exact byte length.
        int inserts = size - text.length();
        for (int offset = 0; inserts > 0; inserts--) {
            offset = text.indexOf("\n", offset);
            text.insert(offset, '\r');
            offset += 2;
        }
        return new Upload(text.toString().getBytes(StandardCharsets.UTF_8), sequence);
    }

    private static void expect(HttpClient client, String url, byte[] data, int status, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(15));
        if (data != null) request.POST(HttpRequest.BodyPublishers.ofByteArray(data));
        var result = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        ContractTest.require(result.statusCode() == status && (body == null || result.body().equals(body)), url + " expected " + status
                + " received " + result.statusCode() + ": " + result.body());
        if (status == 405) ContractTest.require(result.headers().firstValue("Allow").isPresent(), "Allow header");
    }
}
