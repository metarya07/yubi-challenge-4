package yubi.audit;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class AuditController {
    static final int LIMIT = 8 * 1024 * 1024;
    private static final String TSV = "text/tab-separated-values;charset=UTF-8";
    private static final String TEXT = "text/plain;charset=UTF-8";
    private final Path reports;

    AuditController(@Value("${audit.data-directory}") String root) {
        reports = Path.of(root).resolve("reports").resolve(Monitor.POLICY);
    }

    @GetMapping("/sample.tsv")
    ResponseEntity<String> sample() throws IOException {
        try (var input = new ClassPathResource("calls.tsv").getInputStream()) {
            return reply(200, TSV, new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @PostMapping("/audit")
    ResponseEntity<String> audit(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > LIMIT) return reply(413, TEXT, "File exceeds 8 MiB.");
        byte[] data = request.getInputStream().readNBytes(LIMIT + 1);
        if (data.length > LIMIT) return reply(413, TEXT, "File exceeds 8 MiB.");
        try (var input = Audit.utf8(new ByteArrayInputStream(data))) {
            return reply(200, TSV, Audit.audit(input).tsv());
        } catch (IllegalArgumentException invalid) {
            return reply(400, TEXT, invalid.getMessage());
        }
    }

    @GetMapping("/reports")
    ResponseEntity<String> reports() throws IOException {
        if (!Files.isDirectory(reports)) return reply(200, TEXT, "");
        try (var files = Files.list(reports)) {
            String listing = files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .map(path -> path.getFileName().toString())
                    .filter(AuditController::isReportName)
                    .sorted().collect(Collectors.joining("\n"));
            return reply(200, TEXT, listing);
        }
    }

    @GetMapping("/reports/{filename}")
    ResponseEntity<String> report(@PathVariable String filename) throws IOException {
        if (isReportName(filename)) {
            Path report = reports.resolve(filename);
            if (Files.isRegularFile(report, LinkOption.NOFOLLOW_LINKS)) {
                return reply(200, TSV, Files.readString(report));
            }
        }
        return reply(404, TEXT, "Report unavailable.");
    }

    private static boolean isReportName(String filename) {
        return filename.matches("[0-9a-f]{64}\\.tsv");
    }

    private static ResponseEntity<String> reply(int status, String type, String text) {
        return ResponseEntity.status(status)
                .cacheControl(CacheControl.noStore())
                .header("Content-Type", type)
                .header("X-Content-Type-Options", "nosniff")
                .body(text);
    }
}
