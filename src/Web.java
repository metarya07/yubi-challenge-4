import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;

class Web {
    private static final int LIMIT = 8 * 1024 * 1024;
    private static final Map<String,String> assets = Map.of("/", "web/index.html",
            "/app.js", "web/app.js", "/style.css", "web/style.css", "/sample.tsv", "samples/calls.tsv");

    public static void main(String[] args) throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8765), 16);
        server.createContext("/", Web::handle);
        server.start();
        System.out.println("Voice audit workspace: http://127.0.0.1:8765");
    }

    private static void handle(HttpExchange x) throws IOException {
        try (x) {
            String path = x.getRequestURI().getPath();
            if (path.equals("/audit") && x.getRequestMethod().equals("POST")) {
                byte[] data = x.getRequestBody().readNBytes(LIMIT + 1);
                if (data.length > LIMIT) { reply(x, 413, "text/plain", "File exceeds 8 MiB."); return; }
                try (var reader = new BufferedReader(new InputStreamReader(
                        new ByteArrayInputStream(data), StandardCharsets.UTF_8))) {
                    var auditor = new Audit.Auditor();
                    Audit.read(reader, auditor::accept);
                    reply(x, 200, "text/tab-separated-values", auditor.finish().tsv());
                } catch (IllegalArgumentException e) { reply(x, 400, "text/plain", e.getMessage()); }
            } else if (assets.containsKey(path) && x.getRequestMethod().equals("GET")) {
                String type = switch (path) {
                    case "/" -> "text/html";
                    case "/app.js" -> "text/javascript";
                    case "/style.css" -> "text/css";
                    default -> "text/tab-separated-values";
                };
                reply(x, 200, type, Files.readString(Path.of(assets.get(path))));
            } else { reply(x, 404, "text/plain", "Unknown route or method."); }
        }
    }

    private static void reply(HttpExchange x, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
    }
}
