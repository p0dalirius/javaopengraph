package io.github.p0dalirius.javaopengraph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ModelTest {
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"tag_reserved", "TaG_Reserved", "hyphen-name", "with space", "é", "line\n"})
    void rejectsInvalidEdgeKinds(String kind) {
        assertNotNull(Edge.validateKind(kind));
        assertThrows(IllegalArgumentException.class, () -> new Edge("start", "end", kind));
    }

    @ParameterizedTest
    @ValueSource(strings = {"A", "_", "0123", "_a__3"})
    void acceptsValidEdgeKinds(String kind) {
        assertNull(Edge.validateKind(kind));
        assertEquals(kind, new Edge("start", "end", kind).getKind());
    }

    @ParameterizedTest
    @MethodSource("invalidPropertyValues")
    void rejectsInvalidPropertyValuesWithoutOverwriting(Object value) {
        Properties properties = new Properties(Map.of("key", "prior"));
        assertFalse(Properties.isValidPropertyValue(value));
        assertThrows(IllegalArgumentException.class, () -> properties.setProperty("key", value));
        assertEquals("prior", properties.getProperty("key"));
    }

    static Stream<Object> invalidPropertyValues() {
        return Stream.of(null, Double.NaN, Double.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Map.of(),
                List.of(false, 0), List.of(1, "1"), Arrays.asList("x", null), List.of(List.of()),
                new BigDecimal("1e309"), new BigDecimal(BigInteger.TEN, Integer.MIN_VALUE));
    }

    @ParameterizedTest
    @MethodSource("validPropertyValues")
    void acceptsPrimitiveAndHomogeneousPropertyValues(Object value) {
        Properties properties = new Properties();
        assertTrue(Properties.isValidPropertyValue(value));
        properties.setProperty("value", value);
        assertEquals(value, properties.getProperty("value"));
        assertTrue(properties.validate().isValid());
    }

    static Stream<Object> validPropertyValues() {
        return Stream.of("", true, 0, (short) 1, -2L, 3.25, 4.5f, new BigDecimal("0.0000000000000000001"),
                new BigInteger("9007199254740993"), List.of(), List.of("a", "b"), List.of(1, -2L, 0.25),
                List.of(true, false));
    }

    @Test
    void supportsLargeIntegersAcrossPropertiesAndMatcherIdentities() {
        BigInteger number = new BigInteger("-" + "9".repeat(4300));
        OpenGraph graph = new OpenGraph();
        Node node = new Node("rack");
        node.setProperty("serial", number);
        graph.addNode(node);
        graph.addEdge(Edge.withEndpoints(Endpoint.byId("rack"),
                Endpoint.byProperty(List.of(new PropertyMatcher("serial", number))), "Links"));
        OpenGraph loaded = new OpenGraph();
        assertTrue(loaded.importFromJson(graph.exportJson()));
        assertEquals(number, loaded.getNodeById("rack").getProperty("serial"));
        assertEquals(graph.getEdges(), loaded.getEdges());
    }

    @Test
    void overflowingDecimalsAreRejectedWhenValidatingMatchers() {
        var matcher = new PropertyMatcher("number", new BigDecimal(BigInteger.TEN, Integer.MIN_VALUE));
        assertFalse(matcher.validate().isValid());
        assertThrows(IllegalArgumentException.class, () -> Edge.withEndpoints(
                Endpoint.byId("rack"), Endpoint.byProperty(List.of(matcher)), "Links"));
    }

    @Test
    void preservesBothIntegerAndDecimalMatchersFromPythonPayloads() {
        OpenGraph graph = new OpenGraph();
        assertTrue(graph.importFromJson("""
                {"graph":{"nodes":[],"edges":[
                  {"kind":"Links","start":{"value":"rack"},"end":{"match_by":"property",
                    "property_matchers":[{"key":"slot","operator":"equals","value":1}]}},
                  {"kind":"Links","start":{"value":"rack"},"end":{"match_by":"property",
                    "property_matchers":[{"key":"slot","operator":"equals","value":1.0}]}}
                ]}}
                """));
        assertEquals(2, graph.getEdgeCount());
        assertNotEquals(graph.getEdges().get(0).getUniqueId(), graph.getEdges().get(1).getUniqueId());
        assertFalse(graph.addEdge(Edge.withEndpoints(Endpoint.byId("rack"),
                Endpoint.byProperty(List.of(new PropertyMatcher("slot", 1L))), "Links")));
        assertFalse(graph.addEdge(Edge.withEndpoints(Endpoint.byId("rack"),
                Endpoint.byProperty(List.of(new PropertyMatcher("slot", new BigDecimal("1")))), "Links")));
        OpenGraph copy = new OpenGraph();
        assertTrue(copy.importFromJson(graph.exportJson()));
        assertEquals(graph.getEdges(), copy.getEdges());
    }

    @Test
    void aWholeBigDecimalMatcherRetainsItsDecimalCategoryOnExport() {
        OpenGraph graph = new OpenGraph();
        graph.addEdge(Edge.withEndpoints(
                Endpoint.byId("rack"),
                Endpoint.byProperty(List.of(new PropertyMatcher("slot", new BigDecimal("1")))), "Links"));
        assertTrue(graph.exportJson().contains("\"value\":1.0"));
        OpenGraph copy = new OpenGraph();
        assertTrue(copy.importFromJson(graph.exportJson()));
        assertEquals(graph.getEdges(), copy.getEdges());
    }

    @Test
    void preservesSignedZeroInPropertiesAndMatcherIdentities() {
        OpenGraph graph = new OpenGraph();
        Node node = new Node("rack");
        node.setProperty("offset", -0.0);
        graph.addNode(node);
        for (double offset : new double[]{0.0, -0.0}) {
            assertTrue(graph.addEdge(Edge.withEndpoints(Endpoint.byId("rack"),
                    Endpoint.byProperty(List.of(new PropertyMatcher("offset", offset))), "Links")));
        }
        assertNotEquals(graph.getEdges().get(0).getUniqueId(), graph.getEdges().get(1).getUniqueId());

        OpenGraph copy = new OpenGraph();
        assertTrue(copy.importFromJson(graph.exportJson()));
        assertEquals(-0.0, copy.getNodeById("rack").getProperty("offset"));
        assertEquals(graph.getEdges(), copy.getEdges());
        assertEquals(graph.getEdges().stream().map(Edge::getUniqueId).toList(),
                copy.getEdges().stream().map(Edge::getUniqueId).toList());
    }

    @Test
    void nodeKindLimitAndReservedPropertyAreEnforced() {
        ArrayList<String> original = new ArrayList<>(List.of("Asset", "Inventory"));
        Node node = new Node("rack", original);
        original.clear();
        assertEquals(List.of("Asset", "Inventory"), node.getKinds());
        assertTrue(node.addKind("Location"));
        assertTrue(node.addKind("Asset"));
        assertFalse(node.addKind("Fourth"));
        assertThrows(UnsupportedOperationException.class, () -> node.getKinds().remove("Asset"));
        node.removeKind("Location");
        assertTrue(node.addKind("Tag_Invalid"));
        node.setProperty("objectid", "invalid");
        assertEquals(2, node.validate().errors().size());
        assertNull(Node.fromMap(node.toMap()));
        assertThrows(IllegalArgumentException.class, () -> new Node("rack", List.of("A", "B", "C", "D")));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"value\":\"\"}", "{\"match_by\":null,\"value\":\"n\"}",
            "{\"value\":\"n\",\"kind\":null}", "{\"value\":123}",
            "{\"match_by\":\"ID\",\"value\":\"n\"}", "{\"value\":\"n\",\"property_matchers\":[]}",
            "{\"match_by\":\"property\",\"value\":null,\"property_matchers\":[]}",
            "{\"match_by\":\"property\",\"property_matchers\":[]}",
            "{\"match_by\":\"property\",\"property_matchers\":[{}]}",
            "{\"match_by\":\"property\",\"property_matchers\":[{\"key\":\"x\",\"operator\":\"contains\",\"value\":4}]}",
            "{\"match_by\":\"property\",\"property_matchers\":[{\"key\":\"x\",\"operator\":\"equals\",\"value\":[]}]}"
    })
    void rejectsMalformedEndpointsWithoutCommittingThePayload(String badEndpoint) {
        String payload = """
                {"graph":{"nodes":[{"id":"new","kinds":[]}],"edges":[
                  {"kind":"Links","start":{"value":"old"},"end":%s}]},
                  "metadata":{"source_kind":"New"}}
                """.formatted(badEndpoint);
        OpenGraph graph = new OpenGraph("Previous");
        graph.addNode(new Node("old"));
        Map<String, Object> initial = graph.exportToMap();
        assertFalse(graph.importFromJson(payload));
        assertEquals(initial, graph.exportToMap());
    }
}
