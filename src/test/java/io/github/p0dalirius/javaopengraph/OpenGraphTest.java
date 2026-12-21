package io.github.p0dalirius.javaopengraph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class OpenGraphTest {
    @TempDir
    Path directory;

    @Test
    void importsAndExportsAllEndpointStrategies() {
        String payload = """
                {
                  "metadata": {"source_kind": "Inventory"},
                  "graph": {
                    "nodes": [{"id": "rack", "kinds": ["Rack"], "properties": {"name": "Bâtiment"}}],
                    "edges": [
                      {"kind": "Contains", "start": {"value": "rack"}, "end": {"value": "shelf"}},
                      {"kind": "Contains", "start": {"value": "rack"}, "end": {
                        "match_by": "name", "value": "shelf", "kind": "Shelf"
                      }},
                      {"kind": "Contains", "start": {"value": "rack"}, "end": {
                        "match_by": "property", "kind": "Shelf",
                        "property_matchers": [{"key": "position", "operator": "equals", "value": 1.25}]
                      }}
                    ]
                  }
                }
                """;
        OpenGraph graph = new OpenGraph();
        assertTrue(graph.importFromJson(payload));
        assertEquals("Inventory", graph.getSourceKind());
        assertEquals("Bâtiment", graph.getNodeById("rack").getProperty("name"));
        assertEquals(3, graph.getEdgeCount());
        assertEquals(1, graph.getIsolatedEdgesCount());
        assertTrue(graph.validateGraph().isValid());

        OpenGraph roundTrip = new OpenGraph();
        assertTrue(roundTrip.importFromJson(graph.exportJson(2)));
        assertEquals(graph.exportToMap(), roundTrip.exportToMap());
        assertFalse(graph.addEdge(Edge.withEndpoints(Endpoint.byId("rack"),
                Endpoint.byProperty(List.of(new PropertyMatcher("position", 1.25)), "Shelf"), "Contains")));
    }

    @Test
    void preservesPrecisionInNumericMatcherIdentities() {
        OpenGraph graph = new OpenGraph();
        for (String number : List.of("1.0000000000000000001", "1.0000000000000000002")) {
            graph.addEdge(Edge.withEndpoints(Endpoint.byId("rack"),
                    Endpoint.byProperty(List.of(new PropertyMatcher("position", new BigDecimal(number)))),
                    "Contains"));
        }
        OpenGraph roundTrip = new OpenGraph();
        assertTrue(roundTrip.importFromJson(graph.exportJson()));
        assertEquals(graph.getEdges(), roundTrip.getEdges());
        assertEquals(2, roundTrip.getEdgeCount());
    }

    @Test
    void enforcesPropertiesAndKeepsGraphOnInvalidImport() {
        Properties properties = new Properties();
        List<Object> numbers = new ArrayList<>(List.of(1, 2.5));
        properties.setProperty("numbers", numbers);
        numbers.add("wrong type");
        assertEquals(List.of(1, 2.5), properties.getProperty("numbers"));
        assertThrows(IllegalArgumentException.class, () -> properties.setProperty("mixed", List.of(1, true)));
        assertThrows(IllegalArgumentException.class, () -> properties.setProperty("none", null));
        assertThrows(IllegalArgumentException.class, () -> properties.setProperty("nan", Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new Edge("a", "b", "TAG_invalid"));

        OpenGraph graph = new OpenGraph("Previous");
        graph.addNode(new Node("old", List.of("Asset"), properties));
        Map<String, Object> before = graph.exportToMap();
        assertFalse(graph.importFromJson("""
                {"graph": {"nodes": [{"id":"new", "kinds":[]}],
                  "edges": [{"kind":"Contains","start":{"value":"new"},"end":{
                    "match_by":"property","value":"invalid","property_matchers":[]
                  }}]},
                  "metadata":{"source_kind":"New"}}
                """));
        assertFalse(graph.importFromJson("""
                {"graph":{"nodes":[],"edges":[]},"metadata":{"other":true}}
                """));
        assertEquals(before, graph.exportToMap());

        assertTrue(graph.importFromJson("""
                {"graph":{"nodes":[{"id":"new","kinds":[]}],"edges":[]}}
                """));
        assertNull(graph.getSourceKind());
        assertEquals(2, graph.getNodeCount());
        assertFalse(graph.exportJson().contains("metadata"));
    }

    @Test
    void supportsDirectedPathsComponentsAndNodeRemoval() {
        OpenGraph graph = new OpenGraph();
        for (String id : List.of("a", "b", "c", "isolated")) {
            graph.addNode(new Node(id));
        }
        graph.addEdges(List.of(new Edge("a", "b", "Links"), new Edge("b", "c", "Links"),
                new Edge("b", "a", "Links"), new Edge("a", "c", "Links")));
        assertEquals(List.of(List.of("a", "c"), List.of("a", "b", "c")), graph.findPaths("a", "c"));
        assertEquals(List.of(List.of("a", "c")), graph.findPaths("a", "c", 2));
        assertEquals(List.of(Set.of("a", "b", "c"), Set.of("isolated")), graph.getConnectedComponents());
        assertTrue(graph.removeNodeById("b"));
        assertEquals(1, graph.getEdgeCount());
        assertEquals(List.of(graph.getNodeById("isolated")), graph.getIsolatedNodes());
    }

    @Test
    void readsIndependentZipMembersAndMergesOnlyCompatiblePayloads() throws IOException {
        Path file = directory.resolve("payloads.ZIP");
        OpenGraph rack = new OpenGraph("Rack");
        rack.addNode(new Node("rack"));
        OpenGraph shelf = new OpenGraph("Shelf");
        shelf.addNode(new Node("shelf"));
        assertTrue(OpenGraph.exportZip(file, Map.of("racks.json", rack, "shelves.json", shelf)));
        assertEquals("Shelf", OpenGraph.loadZip(file).get("shelves.json").getSourceKind());

        OpenGraph merged = new OpenGraph("Previous");
        merged.addNode(new Node("existing"));
        assertFalse(merged.importFromFile(file));
        assertEquals("Previous", merged.getSourceKind());
        assertEquals(1, merged.getNodeCount());

        shelf.setSourceKind("Rack");
        assertTrue(OpenGraph.exportZip(file, Map.of("racks.json", rack, "shelves.json", shelf)));
        assertTrue(merged.importFromFile(file));
        assertEquals("Rack", merged.getSourceKind());
        assertEquals(3, merged.getNodeCount());

        assertTrue(OpenGraph.exportZip(file, Map.of("racks.json", rack, "duplicate.json", rack)));
        assertFalse(merged.importFromFile(file));
        assertEquals(3, merged.getNodeCount());
    }

    @Test
    void rejectsBadArchiveMembersAndPreservesExistingDestination() throws IOException {
        Path file = directory.resolve("payload.zip");
        OpenGraph graph = new OpenGraph();
        assertTrue(graph.exportToFile(file));
        byte[] before = Files.readAllBytes(file);
        assertFalse(OpenGraph.exportZip(file, Map.of("nested/payload.json", graph)));
        assertArrayEquals(before, Files.readAllBytes(file));

        graph.addNode(new Node("bad:id"));
        assertFalse(graph.exportToFile(file));
        assertArrayEquals(before, Files.readAllBytes(file));

        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("valid.json"));
            zip.write(new OpenGraph().exportJson().getBytes(StandardCharsets.UTF_8));
            zip.putNextEntry(new ZipEntry("bad.json"));
            zip.write("{".getBytes(StandardCharsets.UTF_8));
        }
        assertThrows(IllegalArgumentException.class, () -> OpenGraph.loadZip(file));
        assertFalse(graph.importFromFile(file));
        assertEquals(1, graph.getNodeCount());
    }

    @Test
    void validationCliReportsMalformedJsonAndAcceptsIndependentZipMembers() throws IOException {
        Path file = directory.resolve("bad.json");
        Files.write(file, new byte[]{(byte) 0xff});
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(output, false, StandardCharsets.UTF_8)) {
            assertEquals(1, Main.run(new String[]{"--debug", "validate", "--file", file.toString(), "--json"},
                    out, new PrintStream(new ByteArrayOutputStream())));
            assertEquals(false, ((Map<?, ?>) Json.parse(output.toString(StandardCharsets.UTF_8))).get("valid"));

            Path archive = directory.resolve("valid.zip");
            assertTrue(OpenGraph.exportZip(archive,
                    Map.of("a.json", new OpenGraph("A"), "b.json", new OpenGraph("B"))));
            output.reset();
            assertEquals(0, Main.run(new String[]{"validate", "--file", archive.toString(), "--json"}, out, out));
            assertEquals(Map.of("valid", true, "errors", List.of()), Json.parse(output.toString(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void validatesStructuredExtensionsAndEnterpriseEnvironmentLinks() {
        ExtensionDefinition definition = new ExtensionDefinition(
                Map.of("name", "Example", "display_name", "Example inventory", "namespace", "Example",
                        "version", "v1.0.0-rc.1"),
                List.of(Map.of("name", "Example_Location", "display_name", "Location", "color", "#abc"),
                        Map.of("name", "Example_Asset", "display_name", "Asset", "info", Map.of("panels", List.of()))),
                List.of(Map.of("name", "Example_Contains", "is_traversable", true)),
                List.of(Map.of("environment_kind", "Example_Location", "source_kind", "Example_Source",
                        "principal_kinds", List.of("Example_Asset"))),
                List.of(Map.of("name", "Example_Finding")));

        assertEquals(definition.toMap(), ExtensionDefinition.fromJson(definition.exportJson(2)).toMap());
        OpenGraph graph = new OpenGraph("Example_Source");
        Node location = new Node("location", List.of("Example_Location"));
        Node asset = new Node("rack", List.of("Example_Asset", "Example_Source"));
        graph.addNodes(List.of(location, asset));
        graph.addEdge(new Edge("location", "rack", "Example_Contains"));
        assertTrue(definition.validateGraph(graph).isValid());
        assertFalse(definition.validateGraph(graph, true).isValid());
        location.setProperty("environmentid", "location");
        location.setProperty("collected", true);
        asset.setProperty("environmentid", "location");
        assertTrue(definition.validateGraph(graph, true).isValid());

        graph.addEdge(new Edge("rack", "location", "Undeclared"));
        assertFalse(definition.validateGraph(graph).isValid());
    }
}
