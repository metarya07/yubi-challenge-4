import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Comparator;

class WebTest {
    static void run() throws Exception {
        Path root = Files.createTempDirectory(Path.of("build"), "web-test-");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        Web.serve(server, root);
        try (var client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            String expected = Files.readString(Path.of("samples/expected.tsv")).replace("\r\n", "\n");
            byte[] sample = Files.readAllBytes(Path.of("samples/calls.tsv"));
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
            expect(client, base + "/audit", null, 405, "Method requires POST.");
            expect(client, base + "/sample.tsv", new byte[0], 405, "Method requires GET.");

            for (int size : new int[]{Web.LIMIT - 1, Web.LIMIT, Web.LIMIT + 1}) {
                var large = largeExport(size);
                expect(client, base + "/audit", large.bytes(), size > Web.LIMIT ? 413 : 200,
                        size > Web.LIMIT ? "File exceeds 8 MiB." : ContractTest.EMPTY.replace(
                                "0\t0\t0\t0\t0", "1\t" + large.events() + "\t1\t0\t0"));
            }
            System.out.println("HTTP: 13 checks passed, including limit-1, limit, limit+1");
        } finally {
            server.stop(0);
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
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
        ContractTest.require(result.statusCode() == status && result.body().equals(body), url + " expected " + status
                + " received " + result.statusCode() + ": " + result.body());
        if (status == 405) ContractTest.require(result.headers().firstValue("Allow").isPresent(), "Allow header");
    }
}
