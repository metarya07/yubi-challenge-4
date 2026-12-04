import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.spi.ToolProvider;

class Build {
    public static void main(String[] args) throws Exception {
        if (!Runtime.version().version().equals(java.util.List.of(25, 0, 2))) {
            throw new IllegalStateException("Use JDK 25.0.2. Found " + Runtime.version());
        }
        String mode = args.length == 0 ? "demo" : args[0];
        String[] sources = switch (mode) {
            case "demo", "audit" -> new String[]{"src/Audit.java"};
            case "monitor" -> new String[]{"src/Audit.java", "src/Monitor.java"};
            case "web" -> new String[]{"src/Audit.java", "src/Web.java", "src/Monitor.java"};
            case "test" -> new String[]{"src/Audit.java", "tests/AuditTest.java", "src/Monitor.java", "tests/MonitorTest.java",
                    "tests/Benchmark.java", "tests/ContractTest.java", "src/Web.java", "tests/WebTest.java"};
            case "benchmark" -> new String[]{"src/Audit.java", "tests/Benchmark.java"};
            default -> throw new IllegalArgumentException("Expected demo, audit, monitor, web, test, or benchmark");
        };
        Path classes = Files.createDirectories(Path.of("build", "classes"));
        var compile = new ArrayList<>(java.util.List.of("-encoding", "UTF-8", "-d", classes.toString()));
        compile.addAll(Arrays.asList(sources));
        int status = ToolProvider.findFirst("javac").orElseThrow().run(System.out, System.err,
                compile.toArray(String[]::new));
        if (status != 0) System.exit(status);

        boolean windows = System.getProperty("os.name").startsWith("Windows");
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString();
        var command = new ArrayList<>(java.util.List.of(javaExecutable, "-Xms128m", "-Xmx512m", "-cp", classes.toString()));
        switch (mode) {
            case "demo" -> command.addAll(java.util.List.of("Audit", "samples/calls.tsv", "samples/expected.tsv"));
            case "audit" -> {
                if (args.length != 2) throw new IllegalArgumentException("Usage: java Build.java audit <events.tsv>");
                command.addAll(java.util.List.of("Audit", args[1]));
            }
            case "monitor" -> {
                command.add("Monitor");
                command.addAll(Arrays.asList(args).subList(1, args.length));
            }
            case "web" -> command.add("Web");
            case "test" -> command.add("AuditTest");
            case "benchmark" -> command.add("Benchmark");
        }
        System.exit(new ProcessBuilder(command).inheritIO().start().waitFor());
    }
}
