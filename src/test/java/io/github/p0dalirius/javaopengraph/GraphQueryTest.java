package io.github.p0dalirius.javaopengraph;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GraphQueryTest {
    @Test
    void dynamicEndpointsDoNotCreateLocalPathsOrMergeComponents() {
        OpenGraph graph = localGraph();
        Edge from = Edge.withEndpoints(Endpoint.byId("a"),
                Endpoint.byProperty(List.of(new PropertyMatcher("one", 1))), "Links");
        Edge to = Edge.withEndpoints(Endpoint.byProperty(List.of(new PropertyMatcher("two", 2))),
                Endpoint.byId("b"), "Links");
        graph.addEdges(List.of(from, to));
        assertEquals(List.of(), graph.findPaths("a", "b"));
        assertEquals(List.of(Set.of("a"), Set.of("b")), graph.getConnectedComponents());
        assertEquals(List.of(from), graph.getEdgesFromNode("a"));
        assertEquals(List.of(), graph.getEdgesFromNode(""));
        assertEquals(List.of(), graph.getIsolatedNodes());
        assertEquals(List.of(), graph.getIsolatedEdges());
    }

    @Test
    void aNameMatchWithTheSameTextAsAnIdDoesNotReferenceThatLocalNode() {
        OpenGraph graph = localGraph();
        Edge byName = Edge.withEndpoints(Endpoint.byName("a", "Asset"), Endpoint.byId("b"), "Links");
        graph.addEdge(byName);
        assertEquals(List.of(graph.getNodeById("a")), graph.getIsolatedNodes());
        assertEquals(List.of(), graph.getEdgesFromNode("a"));
        assertEquals(List.of(byName), graph.getEdgesToNode("b"));
        assertEquals(List.of(), graph.findPaths("a", "b"));
        assertTrue(graph.removeNodeById("a"));
        assertEquals(List.of(byName), graph.getEdges());
        assertTrue(graph.removeNodeById("b"));
        assertEquals(List.of(), graph.getEdges());
    }

    @Test
    void danglingIdEdgesStillParticipateInLocalQueries() {
        OpenGraph graph = localGraph();
        Edge outgoing = new Edge("a", "external", "Links");
        Edge incoming = new Edge("external", "b", "Links");
        graph.addEdges(List.of(outgoing, incoming));
        assertEquals(List.of(outgoing, incoming), graph.getIsolatedEdges());
        assertEquals(List.of(Set.of("a", "external", "b")), graph.getConnectedComponents());
        assertEquals(List.of(List.of("a", "external", "b")), graph.findPaths("a", "b", 3));
        assertEquals(List.of(), graph.findPaths("a", "external"));
        assertTrue(graph.validateGraph().isValid());
    }

    @Test
    void pathsWithinTheDepthLimitAreDistinctNodeSequences() {
        OpenGraph graph = localGraph();
        graph.addEdge(new Edge("a", "b", "Links"));
        graph.addEdge(new Edge("a", "b", "Connects"));
        assertEquals(List.of(List.of("a", "b")), graph.findPaths("a", "b", 2));
        assertEquals(List.of(List.of("a")), graph.findPaths("a", "a", 1));
        assertEquals(List.of(), graph.findPaths("a", "a", 0));
        assertEquals(List.of(), graph.findPaths("a", "a", -1));
        assertEquals(2, graph.getEdgesFromNode("a").size());
    }

    @Test
    void differentialCheckOfEveryDirectedGraphOnThreeNodes() {
        List<String> ids = List.of("a", "b", "c");
        for (int mask = 0; mask < 1 << (ids.size() * ids.size()); mask++) {
            boolean[][] adjacency = new boolean[ids.size()][ids.size()];
            OpenGraph graph = new OpenGraph();
            ids.forEach(id -> graph.addNode(new Node(id)));
            for (int from = 0; from < ids.size(); from++) {
                for (int to = 0; to < ids.size(); to++) {
                    if ((mask & (1 << (from * ids.size() + to))) != 0) {
                        adjacency[from][to] = true;
                        graph.addEdge(new Edge(ids.get(from), ids.get(to), "Links"));
                    }
                }
            }

            Set<Set<String>> expectedComponents = components(ids, adjacency);
            assertEquals(expectedComponents, new HashSet<>(graph.getConnectedComponents()), "mask " + mask);
            List<String> isolated = new ArrayList<>();
            for (int from = 0; from < ids.size(); from++) {
                if (expectedComponents.contains(Set.of(ids.get(from))) && !adjacency[from][from]) {
                    isolated.add(ids.get(from));
                }
                for (int to = 0; to < ids.size(); to++) {
                    for (int depth = 1; depth <= ids.size(); depth++) {
                        List<List<String>> expected = paths(ids, adjacency, from, to, depth);
                        List<List<String>> actual = graph.findPaths(ids.get(from), ids.get(to), depth);
                        assertEquals(expected.size(), actual.size(), "mask " + mask);
                        assertEquals(Set.copyOf(expected), Set.copyOf(actual), "mask " + mask);
                    }
                }
            }
            assertEquals(isolated, graph.getIsolatedNodes().stream().map(Node::getId).toList());
        }
    }

    @Test
    void importsReplaceDuplicateRecordsAndClearPreservesMetadata() {
        OpenGraph graph = new OpenGraph("Previous");
        Node original = new Node("a");
        graph.addNode(original);
        Edge originalEdge = new Edge("a", "b", "Links");
        graph.addEdge(originalEdge);
        assertFalse(graph.addNode(new Node("a")));
        assertFalse(graph.addEdge(new Edge("a", "b", "Links")));
        assertSame(original, graph.getNodeById("a"));
        assertSame(originalEdge, graph.getEdges().get(0));

        assertTrue(graph.importFromJson("""
                {"graph":{"nodes":[{"id":"a","kinds":["Asset"]},{"id":"a","kinds":["Location"]}],
                  "edges":[
                    {"kind":"Links","start":{"value":"a"},"end":{"value":"b"},"properties":{"value":1}},
                    {"kind":"Links","start":{"value":"a"},"end":{"value":"b"},"properties":{"value":2}}
                  ]},"metadata":{"source_kind":"New"}}
                """));
        assertEquals(List.of("Location"), graph.getNodeById("a").getKinds());
        assertEquals(Map.of("value", 2), graph.getEdges().get(0).getProperties().toMap());
        assertEquals(2, graph.size());
        graph.clear();
        assertEquals(0, graph.size());
        assertEquals("New", graph.getSourceKind());
    }

    private static OpenGraph localGraph() {
        OpenGraph graph = new OpenGraph();
        graph.addNodes(List.of(new Node("a"), new Node("b")));
        return graph;
    }

    private static Set<Set<String>> components(List<String> ids, boolean[][] adjacency) {
        int count = ids.size();
        boolean[][] reachable = new boolean[count][count];
        for (int from = 0; from < count; from++) {
            for (int to = 0; to < count; to++) {
                reachable[from][to] = from == to || adjacency[from][to] || adjacency[to][from];
            }
        }
        for (int via = 0; via < count; via++) {
            for (int from = 0; from < count; from++) {
                for (int to = 0; to < count; to++) {
                    reachable[from][to] |= reachable[from][via] && reachable[via][to];
                }
            }
        }
        Set<Set<String>> components = new HashSet<>();
        for (int from = 0; from < count; from++) {
            Set<String> component = new HashSet<>();
            for (int to = 0; to < count; to++) {
                if (reachable[from][to]) {
                    component.add(ids.get(to));
                }
            }
            components.add(component);
        }
        return components;
    }

    private static List<List<String>> paths(List<String> ids, boolean[][] adjacency, int from, int to, int depth) {
        List<List<String>> matches = new ArrayList<>();
        visit(ids, adjacency, from, to, depth, new ArrayList<>(), matches);
        return matches;
    }

    private static void visit(List<String> ids, boolean[][] adjacency, int at, int to, int depth,
                              List<String> path, List<List<String>> matches) {
        path.add(ids.get(at));
        if (at == to) {
            matches.add(List.copyOf(path));
        } else if (depth > 1) {
            for (int next = 0; next < ids.size(); next++) {
                if (adjacency[at][next] && !path.contains(ids.get(next))) {
                    visit(ids, adjacency, next, to, depth - 1, path, matches);
                }
            }
        }
        path.remove(path.size() - 1);
    }
}
