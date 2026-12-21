package io.github.p0dalirius.javaopengraph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PayloadIoTest {
    private static final String VALID = """
            {"graph":{"nodes":[{"id":"Étage","kinds":["Asset"]}],"edges":[]}}
            """;

    @TempDir
    Path directory;

    @ParameterizedTest
    @ValueSource(strings = {"UTF-8", "UTF-8-BOM", "UTF-16", "UTF-16BE", "UTF-16LE",
            "UTF-32BE", "UTF-32LE", "UTF-32BE-BOM", "UTF-32LE-BOM"})
    void readsJsonEncodingsAcceptedByPythonZipImporter(String encoding) throws IOException {
        boolean bom = encoding.endsWith("-BOM");
        String charset = bom ? encoding.substring(0, encoding.length() - "-BOM".length()) : encoding;
        Path file = writeZip("data.json", (bom ? "\ufeff" + VALID : VALID).getBytes(Charset.forName(charset)),
                StandardCharsets.UTF_8);
        assertNotNull(OpenGraph.loadZip(file).get("data.json").getNodeById("Étage"));
    }

    @Test
    void readsLegacyZipMemberNamesAndUtf8Names() throws IOException {
        for (Charset charset : new Charset[]{Charset.forName("IBM437"), StandardCharsets.UTF_8}) {
            Path file = writeZip("équipement.json", VALID.getBytes(StandardCharsets.UTF_8), charset);
            assertEquals(1, OpenGraph.loadZip(file).get("équipement.json").getNodeCount());
        }
    }

    @Test
    void readsAndWritesArchivePathsInAnotherFileSystem() throws IOException {
        Path outer = directory.resolve("outer.zip");
        URI uri = URI.create("jar:" + outer.toUri());
        try (var filesystem = FileSystems.newFileSystem(uri, Map.of("create", "true"))) {
            Path file = filesystem.getPath("/inner.zip");
            OpenGraph graph = new OpenGraph("Inventory");
            graph.addNode(new Node("rack"));
            assertTrue(graph.exportToFile(file));
            assertEquals(graph.exportToMap(), OpenGraph.loadZip(file).get("payload.json").exportToMap());
            assertTrue(new OpenGraph().importFromFile(file));
        }
    }

    @Test
    void exportingToTheRootOfAFileSystemReturnsFalse() throws IOException {
        URI uri = URI.create("jar:" + directory.resolve("outer.zip").toUri());
        try (var filesystem = FileSystems.newFileSystem(uri, Map.of("create", "true"))) {
            assertFalse(OpenGraph.exportZip(filesystem.getPath("/"), Map.of("data.json", new OpenGraph())));
        }
    }

    @Test
    void failedZipWritesRemoveTemporaryFiles() throws IOException {
        Path destination = Files.createDirectory(directory.resolve("destination.zip"));
        Files.writeString(destination.resolve("existing"), "unchanged");
        assertFalse(OpenGraph.exportZip(destination, Map.of("data.json", new OpenGraph())));
        assertEquals("unchanged", Files.readString(destination.resolve("existing")));
        try (var files = Files.list(directory)) {
            assertEquals(List.of(destination), files.toList());
        }
    }

    @Test
    void rejectsMalformedUtf8InJsonAndZipPayloads() throws IOException {
        byte[] prefix = "{\"graph\":{\"nodes\":[{\"id\":\"".getBytes(StandardCharsets.UTF_8);
        byte[] suffix = "\",\"kinds\":[]}],\"edges\":[]}}".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(prefix);
        data.write(new byte[]{(byte) 0xc0, (byte) 0xaf});
        data.write(suffix);
        Path json = directory.resolve("invalid.json");
        Files.write(json, data.toByteArray());
        OpenGraph graph = new OpenGraph();
        assertFalse(graph.importFromFile(json));
        Path zip = writeZip("data.json", data.toByteArray(), StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> OpenGraph.loadZip(zip));
    }

    @Test
    void rejectsAZipWithDuplicateNames() throws IOException {
        Path file = directory.resolve("duplicates.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (String name : new String[]{"one.json", "two.json"}) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(VALID.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        byte[] data = Files.readAllBytes(file);
        byte[] original = "two.json".getBytes(StandardCharsets.UTF_8);
        byte[] replacement = "one.json".getBytes(StandardCharsets.UTF_8);
        for (int index = 0; index <= data.length - original.length; index++) {
            if (Arrays.equals(data, index, index + original.length, original, 0, original.length)) {
                System.arraycopy(replacement, 0, data, index, replacement.length);
            }
        }
        Files.write(file, data);
        assertThrows(IllegalArgumentException.class, () -> OpenGraph.loadZip(file));
    }

    @Test
    void rejectsBadChecksumsAndTruncatedArchivesWithoutReplacingExistingGraph() throws IOException {
        Path file = writeZip("data.json", VALID.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        byte[] original = Files.readAllBytes(file);
        byte[] invalid = original.clone();
        int centralDirectory = indexOf(invalid, new byte[]{'P', 'K', 1, 2});
        assertTrue(centralDirectory >= 0);
        invalid[centralDirectory + 16] ^= 1;
        Files.write(file, invalid);
        assertThrows(IllegalArgumentException.class, () -> OpenGraph.loadZip(file));

        Files.write(file, Arrays.copyOf(original, original.length - 12));
        OpenGraph graph = new OpenGraph("Previous");
        graph.addNode(new Node("existing"));
        assertFalse(graph.importFromFile(file));
        assertEquals("Previous", graph.getSourceKind());
        assertEquals(1, graph.getNodeCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"..\\data.json", "../data.json", "dir/data.json", "dir\\data.json",
            ".json", "payload.yml", "folder.json/"})
    void rejectsNonFlatOrNonJsonZipMembers(String name) throws IOException {
        Path file = writeZip(name, VALID.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> OpenGraph.loadZip(file));
        assertFalse(OpenGraph.exportZip(file, Map.of(name, new OpenGraph())));
    }

    @Test
    void zipRoundTripSupportsMetadataOmissionAndEmptyPayloads() throws IOException {
        Path file = directory.resolve("payload.ZIP");
        OpenGraph graph = new OpenGraph("Inventory");
        assertTrue(graph.exportToFile(file, false, 2));
        OpenGraph result = OpenGraph.loadZip(file).get("payload.json");
        assertNull(result.getSourceKind());
        assertEquals(0, result.size());
        assertEquals("Inventory", graph.getSourceKind());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "[]", "false", "null", "{\"graph\":{}}",
            "{\"graph\":{\"nodes\":{},\"edges\":[]}}", "{\"graph\":{\"edges\":[]}}",
            "{\"graph\":{\"nodes\":[],\"edges\":null}}",
            "{\"graph\":{\"nodes\":[],\"edges\":[]},\"metadata\":{\"source_kind\":true}}",
            "{\"graph\":{\"nodes\":[],\"edges\":[]},\"metadata\":[]}",
            "{\"graph\":{\"nodes\":[],\"edges\":[]}} true"})
    void failedFileImportsKeepTheGraphUnchanged(String content) throws IOException {
        Path file = directory.resolve("payload.json");
        Files.writeString(file, content);
        OpenGraph graph = new OpenGraph("Previous");
        graph.addNode(new Node("old"));
        Map<String, Object> initial = graph.exportToMap();
        assertFalse(graph.importFromFile(file));
        assertEquals(initial, graph.exportToMap());
    }

    @Test
    void cliPrintsEmptyCountsAndKeepsJsonOutputSeparateFromDiagnostics() throws IOException {
        Path file = directory.resolve("payload.json");
        assertTrue(new OpenGraph().exportToFile(file));
        CliResult result = run("info", "--file=" + file, "--json", "--debug");
        assertEquals(0, result.status);
        Map<?, ?> report = (Map<?, ?>) Json.parse(result.stdout);
        Map<String, Integer> emptyCounts = Map.of("total", 0, "connected", 0, "isolated", 0);
        assertEquals(emptyCounts, report.get("nodes"));
        assertEquals(emptyCounts, report.get("edges"));
        assertNull(report.get("source_kind"));
        assertTrue(result.stderr.contains("Loading"));
    }

    @Test
    void cliAcceptsRepeatedDebugFlagsAndPrintsHumanReadableResults() {
        Path file = writeCliGraph();
        CliResult valid = run("--debug", "--debug", "validate", "--file", file.toString());
        assertEquals(0, valid.status);
        assertTrue(valid.stdout.contains("validation passed"));
        assertTrue(valid.stderr.contains("Loading"));
        assertTrue(run("info", "--file", file.toString()).stdout.contains("2 total, 2 connected"));
        CliResult missing = run("info", "--file", directory.resolve("missing.json").toString());
        assertEquals(1, missing.status);
        assertTrue(missing.stderr.contains("Could not load"));
    }

    @Test
    void showpathsHonorsStartKindDepthAndOutputFormat() {
        Path file = writeCliGraph();
        String[] common = {"showpaths", "--file", file.toString(), "--start-node-id", "rack",
                "--end-node-id", "shelf"};
        var args = new ArrayList<>(List.of(common));
        args.addAll(List.of("--start-node-kind", "Rack"));
        assertEquals("rack -> shelf", run(args.toArray(String[]::new)).stdout.strip());

        args.addAll(List.of("--max-depth", "1", "--json"));
        assertEquals(List.of(), Json.parse(run(args.toArray(String[]::new)).stdout));

        args = new ArrayList<>(List.of(common));
        args.addAll(List.of("--start-node-kind", "Shelf"));
        assertEquals("No paths found", run(args.toArray(String[]::new)).stdout.strip());

        args.addAll(List.of("--max-depth", "abc"));
        assertEquals(2, run(args.toArray(String[]::new)).status);
    }

    @Test
    void cliHandlesHelpInvalidArgumentsAndMissingFiles() {
        assertEquals(0, run("--help").status);
        assertEquals(2, run("unknown").status);
        assertEquals(2, run("validate", "--file").status);
        assertEquals(2, run("info", "--json=yes").status);
        CliResult missing = run("validate", "--file", directory.resolve("missing.json").toString(), "--json");
        assertEquals(1, missing.status);
        assertEquals(false, ((Map<?, ?>) Json.parse(missing.stdout)).get("valid"));
    }

    private Path writeZip(String name, byte[] payload, Charset charset) throws IOException {
        Path file = directory.resolve("encoded.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file), charset)) {
            zip.putNextEntry(new ZipEntry(name));
            zip.write(payload);
        }
        return file;
    }

    private Path writeCliGraph() {
        OpenGraph graph = new OpenGraph("Inventory");
        graph.addNode(new Node("rack", List.of("Rack")));
        graph.addNode(new Node("shelf", List.of("Shelf")));
        graph.addEdge(new Edge("rack", "shelf", "Contains"));
        Path file = directory.resolve("graph.json");
        assertTrue(graph.exportToFile(file));
        return file;
    }

    private static int indexOf(byte[] data, byte[] target) {
        for (int index = 0; index <= data.length - target.length; index++) {
            if (Arrays.equals(data, index, index + target.length, target, 0, target.length)) {
                return index;
            }
        }
        return -1;
    }

    private static CliResult run(String... args) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(stdout, false, StandardCharsets.UTF_8);
             PrintStream err = new PrintStream(stderr, false, StandardCharsets.UTF_8)) {
            return new CliResult(Main.run(args, out, err),
                    stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
        }
    }

    private record CliResult(int status, String stdout, String stderr) {
    }
}
