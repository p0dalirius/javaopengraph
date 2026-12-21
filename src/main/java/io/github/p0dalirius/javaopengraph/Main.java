package io.github.p0dalirius.javaopengraph;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Command-line entry point for inspecting local OpenGraph files. */
public final class Main {
    private static final String USAGE = """
            Usage: java -jar javaopengraph-*-cli.jar [--debug] <command> [options]
              info      --file PATH [--json]
              validate  --file PATH [--json]
              showpaths --file PATH --start-node-id ID --end-node-id ID
                        [--start-node-kind KIND] [--max-depth N] [--json]
            """;

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        List<String> options = new ArrayList<>(List.of(args));
        boolean debug = options.removeIf("--debug"::equals);
        if (options.contains("--help") || options.contains("-h")) {
            out.print(USAGE);
            return 0;
        }
        try {
            if (options.isEmpty()) {
                throw new IllegalArgumentException("A command is required");
            }
            String command = options.remove(0);
            Set<String> allowed = switch (command) {
                case "info", "validate" -> Set.of("--file", "--json");
                case "showpaths" -> Set.of("--file", "--json", "--start-node-id", "--end-node-id",
                        "--start-node-kind", "--max-depth");
                default -> throw new IllegalArgumentException("Unknown command: " + command);
            };
            Map<String, String> flags = parseOptions(options, allowed);
            Path file = Path.of(require(flags, "--file"));
            boolean json = flags.containsKey("--json");
            if (debug) {
                err.println("Loading OpenGraph data from " + file);
            }
            if (command.equals("validate")) {
                return validate(file, json, out, err);
            }
            if (command.equals("showpaths")) {
                return showPaths(file, flags, json, out, err);
            }
            return info(file, json, out, err);
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            err.print(USAGE);
            return 2;
        }
    }

    private static Map<String, String> parseOptions(List<String> options, Set<String> allowed) {
        Map<String, String> flags = new HashMap<>();
        for (int index = 0; index < options.size(); index++) {
            String[] parts = options.get(index).split("=", 2);
            String option = parts[0];
            if (!allowed.contains(option)) {
                throw new IllegalArgumentException("Unknown option: " + option);
            }
            if (option.equals("--json") && parts.length == 1) {
                flags.put(option, "");
            } else if (option.equals("--json")) {
                throw new IllegalArgumentException("--json takes no value");
            } else if (parts.length == 2) {
                flags.put(option, parts[1]);
            } else if (index + 1 < options.size() && !options.get(index + 1).startsWith("--")) {
                flags.put(option, options.get(++index));
            } else {
                throw new IllegalArgumentException(option + " requires a value");
            }
        }
        return flags;
    }

    private static String require(Map<String, String> flags, String key) {
        String value = flags.get(key);
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("Missing required option: " + key);
        }
        return value;
    }

    private static int validate(Path file, boolean json, PrintStream out, PrintStream err) {
        OpenGraph graph = new OpenGraph();
        ValidationResult result;
        if (OpenGraph.isZip(file)) {
            try {
                OpenGraph.loadZip(file);
                result = new ValidationResult(List.of());
            } catch (IOException | IllegalArgumentException e) {
                result = new ValidationResult(List.of("Could not load " + file + ": " + e.getMessage()));
            }
        } else if (graph.importFromFile(file)) {
            result = graph.validateGraph();
        } else {
            result = new ValidationResult(List.of("Could not load OpenGraph data from " + file));
        }

        if (json) {
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("valid", result.isValid());
            report.put("errors", result.errors());
            out.println(Json.write(report, 2));
        } else if (result.isValid()) {
            out.println("OpenGraph validation passed");
        } else {
            result.errors().forEach(err::println);
        }
        return result.isValid() ? 0 : 1;
    }

    private static int info(Path file, boolean json, PrintStream out, PrintStream err) {
        OpenGraph graph = new OpenGraph();
        if (!graph.importFromFile(file)) {
            return loadError(file, err);
        }
        int isolatedNodes = graph.getIsolatedNodesCount();
        int isolatedEdges = graph.getIsolatedEdgesCount();
        if (json) {
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("source_kind", graph.getSourceKind());
            report.put("nodes", counts(graph.getNodeCount(), isolatedNodes));
            report.put("edges", counts(graph.getEdgeCount(), isolatedEdges));
            out.println(Json.write(report, 2));
        } else {
            out.println("Source kind: " + graph.getSourceKind());
            out.printf("Nodes: %d total, %d connected, %d isolated%n",
                    graph.getNodeCount(), graph.getNodeCount() - isolatedNodes, isolatedNodes);
            out.printf("Edges: %d total, %d connected, %d isolated%n",
                    graph.getEdgeCount(), graph.getEdgeCount() - isolatedEdges, isolatedEdges);
        }
        return 0;
    }

    private static Map<String, Integer> counts(int total, int isolated) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("total", total);
        counts.put("connected", total - isolated);
        counts.put("isolated", isolated);
        return counts;
    }

    private static int showPaths(Path file, Map<String, String> flags, boolean json, PrintStream out, PrintStream err) {
        String start = require(flags, "--start-node-id");
        String end = require(flags, "--end-node-id");
        int maxDepth;
        try {
            maxDepth = Integer.parseInt(flags.getOrDefault("--max-depth", "10"));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("--max-depth requires an integer");
        }
        OpenGraph graph = new OpenGraph();
        if (!graph.importFromFile(file)) {
            return loadError(file, err);
        }
        Node startNode = graph.getNodeById(start);
        String kind = flags.get("--start-node-kind");
        List<List<String>> paths = List.of();
        if (startNode != null && (kind == null || startNode.hasKind(kind))) {
            paths = graph.findPaths(start, end, maxDepth);
        }
        if (json) {
            out.println(Json.write(paths, 2));
        } else if (paths.isEmpty()) {
            out.println("No paths found");
        } else {
            paths.forEach(path -> out.println(String.join(" -> ", path)));
        }
        return 0;
    }

    private static int loadError(Path file, PrintStream err) {
        err.println("Could not load OpenGraph data from " + file);
        return 1;
    }
}
