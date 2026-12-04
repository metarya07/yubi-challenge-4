import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;

class Web {
    static final int LIMIT = 8 * 1024 * 1024;
    private static final Map<String,String> assets = Map.of("/", "web/index.html",
            "/app.js", "web/app.js", "/style.css", "web/style.css", "/sample.tsv", "samples/calls.tsv");

    public static void main(String[] args) throws IOException {
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8765), 16);
        } catch (BindException busy) {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 16);
        }
        serve(server, Monitor.DEFAULT_ROOT);
        System.out.println("Voice audit workspace: http://127.0.0.1:" + server.getAddress().getPort());
    }

    static void serve(HttpServer server, Path root) {
        server.createContext("/", exchange -> handle(exchange, root));
        server.start();
    }

    private static void handle(HttpExchange x, Path root) throws IOException {
        try (x) {
            String path = x.getRequestURI().getPath();
            Path reports = root.resolve("reports").resolve(Monitor.POLICY);
            boolean reportPath = path.matches("/reports/[0-9a-f]{64}\\.tsv");
            String allowed = path.equals("/audit") ? "POST"
                    : path.equals("/reports") || reportPath || assets.containsKey(path) ? "GET" : null;
            if (allowed != null && !allowed.equals(x.getRequestMethod())) {
                x.getResponseHeaders().set("Allow", allowed);
                reply(x, 405, "text/plain", "Method requires " + allowed + ".");
                return;
            }
            if (path.equals("/reports") && x.getRequestMethod().equals("GET")) {
                String list = "";
                if (Files.isDirectory(reports)) {
                    try (var files = Files.list(reports)) {
                        list = files.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                                .map(p -> p.getFileName().toString())
                                .filter(name -> name.matches("[0-9a-f]{64}\\.tsv"))
                                .sorted().collect(java.util.stream.Collectors.joining("\n"));
                    }
                }
                reply(x, 200, "text/plain", list);
            } else if (path.matches("/reports/[0-9a-f]{64}\\.tsv") && x.getRequestMethod().equals("GET")) {
                Path report = reports.resolve(path.substring("/reports/".length()));
                if (Files.isRegularFile(report, LinkOption.NOFOLLOW_LINKS)) reply(x, 200, "text/tab-separated-values", Files.readString(report));
                else reply(x, 404, "text/plain", "Report unavailable.");
            } else if (path.equals("/audit") && x.getRequestMethod().equals("POST")) {
                byte[] data = x.getRequestBody().readNBytes(LIMIT + 1);
                if (data.length > LIMIT) { reply(x, 413, "text/plain", "File exceeds 8 MiB."); return; }
                try (var reader = Audit.utf8(new ByteArrayInputStream(data))) {
                    reply(x, 200, "text/tab-separated-values", Audit.audit(reader).tsv());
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
