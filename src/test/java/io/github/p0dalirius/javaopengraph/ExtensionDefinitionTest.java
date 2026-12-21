package io.github.p0dalirius.javaopengraph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExtensionDefinitionTest {
    @ParameterizedTest
    @ValueSource(strings = {"v0.0.0", "v2.1.3-alpha.1+Build.001", "v1.0.0-0", "v1.0.0-01x", "v1.0.0+01"})
    void acceptsValidSemver(String version) {
        assertTrue(definition(version).validate().isValid());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.0.0", "v01.0.0", "v1.0.0-01", "v1.0.0-beta.00", "v1.0.0-",
            "v1.0.0+foo.", "v1.0.0-a..b", "v1.0.0\n"})
    void rejectsInvalidSemver(String version) {
        ExtensionDefinition definition = definition(version);
        assertFalse(definition.validate().isValid());
        assertThrows(IllegalArgumentException.class, definition::exportJson);
    }

    @Test
    void validatesLongVersionsWithoutOverflowingTheStack() {
        String identifiers = "alpha.".repeat(10_000);
        assertTrue(definition("v1.0.0-" + identifiers + "1+" + identifiers + "build").validate().isValid());
        assertFalse(definition("v1.0.0-" + identifiers + "01").validate().isValid());
        assertFalse(definition("v1.0.0+" + identifiers).validate().isValid());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u00a0", "\u2007", "\u0085", "\u202f"})
    void rejectsDefinitionFieldsThatOnlyContainUnicodeWhitespace(String whitespace) {
        var metadata = new LinkedHashMap<>(schema("v1.0.0"));
        metadata.put("display_name", whitespace);
        ExtensionDefinition definition = new ExtensionDefinition(metadata,
                List.of(Map.of("name", "Example_" + whitespace, "display_name", whitespace)),
                List.of(), List.of(Map.of("environment_kind", "Example_Asset",
                        "source_kind", whitespace, "principal_kinds", List.of())));
        List<String> errors = definition.validate().errors();
        for (String field : List.of("schema.display_name", "node_kinds[0].name",
                "node_kinds[0].display_name", "environments[0].source_kind")) {
            assertTrue(errors.stream().anyMatch(error -> error.startsWith(field + " ")), field);
        }
    }

    @Test
    void rejectsCyclicJsonContainersWithoutOverflowingTheStack() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("self", schema);
        assertThrows(IllegalArgumentException.class, () -> new ExtensionDefinition(schema, List.of(), List.of()));

        List<Object> panels = new ArrayList<>();
        panels.add(Map.of("panels", panels));
        assertThrows(IllegalArgumentException.class, () -> new ExtensionDefinition(
                Map.of("info", Map.of("panels", panels)), List.of(), List.of()));
    }

    @Test
    void sharedDefinitionContainersAreCopiedIndependently() {
        List<Object> panels = new ArrayList<>(List.of("overview"));
        Map<String, Object> shared = Map.of("panels", panels);
        ExtensionDefinition definition = new ExtensionDefinition(
                schema("v1.0.0"), List.of(Map.of("name", "Example_Asset", "display_name", "Asset", "info", shared)),
                List.of(Map.of("name", "Example_Contains", "info", shared)));
        panels.clear();
        Map<String, Object> expected = definition.toMap();
        assertTrue(definition.exportJson().contains("overview"));
        definition.toMap().clear();
        assertEquals(expected, definition.toMap());
    }

    @Test
    void reportsAllInvalidDeclarationAndEnvironmentFields() {
        ExtensionDefinition definition = ExtensionDefinition.fromJson("""
                {
                  "schema":{"name":"Example","display_name":"Example","namespace":"Example","version":"v1.0.0"},
                  "node_kinds":[
                    {"name":"Example_Asset","display_name":"Asset","color":"red","is_display_kind":"yes",
                      "icon":3,"description":null,"info":[]},
                    {"name":"Example_Asset","display_name":"  "},
                    17
                  ],
                  "relationship_kinds":[{"name":"Example_Invalid-Edge","is_traversable":3}],
                  "environments":[
                    {"environment_kind":"Example_Missing","source_kind":"Example_Asset","principal_kinds":["Other"]},
                    {"environment_kind":"Example_Asset","source_kind":""},
                    {"environment_kind":"Example_Asset","source_kind":"Example_Source","principal_kinds":[]}
                  ],
                  "relationship_findings":[4]
                }
                """);
        List<String> errors = definition.validate().errors();
        for (String field : List.of("node_kinds[0].color", "node_kinds[0].is_display_kind",
                "node_kinds[0].icon", "node_kinds[0].description", "node_kinds[0].info",
                "node_kinds[1].name", "node_kinds[1].display_name", "node_kinds[2]",
                "relationship_kinds[0].name", "relationship_kinds[0].is_traversable",
                "environments[0].environment_kind", "environments[0].source_kind",
                "environments[0].principal_kinds", "environments[1].source_kind", "environments[1].principal_kinds",
                "environments[2].environment_kind", "relationship_findings")) {
            assertTrue(errors.stream().anyMatch(error -> error.startsWith(field + " ")), field);
        }
    }

    @Test
    void enterpriseEnvironmentLinksCheckAllowedKindsAndCollectedType() {
        ExtensionDefinition definition = new ExtensionDefinition(schema("v1.0.0"), List.of(
                Map.of("name", "Example_Asset", "display_name", "Asset"),
                Map.of("name", "Example_Location", "display_name", "Location"),
                Map.of("name", "Example_Campus", "display_name", "Campus")), List.of(), List.of(
                Map.of("environment_kind", "Example_Location", "source_kind", "Example_LocationSource",
                        "principal_kinds", List.of("Example_Asset")),
                Map.of("environment_kind", "Example_Campus", "source_kind", "Example_CampusSource",
                        "principal_kinds", List.of())));

        OpenGraph graph = new OpenGraph();
        Node asset = new Node("asset", List.of("Example_Asset"));
        Node location = new Node("location", List.of("Example_Location"));
        Node campus = new Node("campus", List.of("Example_Campus"));
        graph.addNodes(List.of(asset, location, campus));
        asset.setProperty("environmentid", "campus");
        location.setProperty("environmentid", "campus");
        location.setProperty("collected", "true");
        campus.setProperty("environmentid", "campus");
        assertTrue(definition.validateGraph(graph).isValid());
        List<String> errors = definition.validateGraph(graph, true).errors();
        assertEquals(2, errors.size());
        assertTrue(errors.stream().anyMatch(error -> error.contains("'asset'")));
        assertTrue(errors.stream().anyMatch(error -> error.contains("boolean collected")));
        asset.setProperty("environmentid", "location");
        location.setProperty("collected", true);
        assertTrue(definition.validateGraph(graph, true).isValid());
    }

    private static ExtensionDefinition definition(String version) {
        return new ExtensionDefinition(schema(version),
                List.of(Map.of("name", "Example_Asset", "display_name", "Asset")), List.of());
    }

    private static Map<String, String> schema(String version) {
        return Map.of("name", "Example", "display_name", "Example", "namespace", "Example", "version", version);
    }
}
