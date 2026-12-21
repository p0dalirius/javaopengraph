package io.github.p0dalirius.javaopengraph;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A mutable BloodHound OpenGraph data payload. */
public final class OpenGraph {
    private final Map<String, Node> nodes = new LinkedHashMap<>();
    private final Map<EdgeKey, Edge> edges = new LinkedHashMap<>();
    private String sourceKind;

    public OpenGraph() {
        this(null);
    }

    public OpenGraph(String sourceKind) {
        this.sourceKind = sourceKind;
    }

    public String getSourceKind() {
        return sourceKind;
    }

    public void setSourceKind(String sourceKind) {
        this.sourceKind = sourceKind;
    }

    public List<Node> getNodes() {
        return List.copyOf(nodes.values());
    }

    public List<Edge> getEdges() {
        return List.copyOf(edges.values());
    }

    /** Adds a node if its ID is absent. Call validateGraph to check schema validity. */
    public boolean addNode(Node node) {
        return node != null && nodes.putIfAbsent(node.getId(), node) == null;
    }

    /** Adds nodes in order, preserving previously added nodes with the same ID. */
    public boolean addNodes(List<Node> records) {
        if (records == null) {
            return false;
        }
        records.forEach(this::addNode);
        return true;
    }

    /** Adds or replaces a node with the same ID. */
    public boolean addNodeWithoutValidation(Node node) {
        if (node == null) {
            return false;
        }
        nodes.put(node.getId(), node);
        return true;
    }

    public boolean addNodesWithoutValidation(List<Node> records) {
        if (records == null) {
            return false;
        }
        records.forEach(this::addNodeWithoutValidation);
        return true;
    }

    /** Adds an edge if its complete relationship identity is absent. */
    public boolean addEdge(Edge edge) {
        return edge != null && edges.putIfAbsent(new EdgeKey(edge), edge) == null;
    }

    /** Returns true if every edge was added. Existing edges are preserved on duplicates. */
    public boolean addEdges(List<Edge> records) {
        if (records == null) {
            return false;
        }
        boolean allAdded = true;
        for (Edge edge : records) {
            if (!addEdge(edge)) {
                allAdded = false;
            }
        }
        return allAdded;
    }

    /** Adds or replaces an edge with the same endpoints and kind. */
    public boolean addEdgeWithoutValidation(Edge edge) {
        if (edge == null) {
            return false;
        }
        edges.put(new EdgeKey(edge), edge);
        return true;
    }

    public boolean addEdgesWithoutValidation(List<Edge> records) {
        if (records == null) {
            return false;
        }
        records.forEach(this::addEdgeWithoutValidation);
        return true;
    }

    public Node getNodeById(String id) {
        return nodes.get(id);
    }

    public List<Node> getNodesByKind(String kind) {
        return nodes.values().stream().filter(node -> node.hasKind(kind)).toList();
    }

    public List<Edge> getEdgesByKind(String kind) {
        return edges.values().stream().filter(edge -> edge.getKind().equals(kind)).toList();
    }

    /** Finds edges whose start endpoint refers to this ID. */
    public List<Edge> getEdgesFromNode(String nodeId) {
        return edges.values().stream().filter(edge -> refersTo(edge.getStart(), nodeId)).toList();
    }

    /** Finds edges whose end endpoint refers to this ID. */
    public List<Edge> getEdgesToNode(String nodeId) {
        return edges.values().stream().filter(edge -> refersTo(edge.getEnd(), nodeId)).toList();
    }

    public int getNodeCount() {
        return nodes.size();
    }

    public int getEdgeCount() {
        return edges.size();
    }

    public List<Node> getIsolatedNodes() {
        Set<String> connected = new HashSet<>();
        for (Edge edge : edges.values()) {
            if (matchesById(edge.getStart())) {
                connected.add(edge.getStartNode());
            }
            if (matchesById(edge.getEnd())) {
                connected.add(edge.getEndNode());
            }
        }
        return nodes.values().stream().filter(node -> !connected.contains(node.getId())).toList();
    }

    /** Finds edges with at least one ID-matched endpoint absent from this payload. */
    public List<Edge> getIsolatedEdges() {
        return edges.values().stream()
                .filter(edge -> isMissing(edge.getStart()) || isMissing(edge.getEnd()))
                .toList();
    }

    private boolean isMissing(Endpoint endpoint) {
        return matchesById(endpoint) && !nodes.containsKey(endpoint.value());
    }

    private static boolean refersTo(Endpoint endpoint, String nodeId) {
        return matchesById(endpoint) && endpoint.value().equals(nodeId);
    }

    private static boolean matchesById(Endpoint endpoint) {
        return Endpoint.MATCH_BY_ID.equals(endpoint.matchBy());
    }

    public int getIsolatedNodesCount() {
        return getIsolatedNodes().size();
    }

    public int getIsolatedEdgesCount() {
        return getIsolatedEdges().size();
    }

    /** Removes the given node and edges with endpoints that refer to its ID. */
    public boolean removeNodeById(String id) {
        if (nodes.remove(id) == null) {
            return false;
        }
        edges.values().removeIf(edge -> refersTo(edge.getStart(), id) || refersTo(edge.getEnd(), id));
        return true;
    }

    public List<List<String>> findPaths(String startId, String endId) {
        return findPaths(startId, endId, 10);
    }

    /** Finds distinct directed vertex sequences through ID matches, bounded by maxDepth vertices. */
    public List<List<String>> findPaths(String startId, String endId, int maxDepth) {
        if (maxDepth < 1 || !nodes.containsKey(startId) || !nodes.containsKey(endId)) {
            return List.of();
        }
        if (startId.equals(endId)) {
            return List.of(List.of(startId));
        }
        Map<String, Set<String>> outgoing = adjacency(false);
        List<List<String>> paths = new ArrayList<>();
        Deque<List<String>> queue = new ArrayDeque<>();
        queue.add(List.of(startId));
        while (!queue.isEmpty()) {
            List<String> path = queue.removeFirst();
            if (path.size() >= maxDepth) {
                continue;
            }
            String current = path.get(path.size() - 1);
            for (String next : outgoing.getOrDefault(current, Set.of())) {
                if (path.contains(next)) {
                    continue;
                }
                List<String> extended = new ArrayList<>(path);
                extended.add(next);
                if (next.equals(endId)) {
                    paths.add(extended);
                } else {
                    queue.addLast(extended);
                }
            }
        }
        return paths;
    }

    /** Finds weakly connected components reachable through ID-matched endpoints from the payload's nodes. */
    public List<Set<String>> getConnectedComponents() {
        Map<String, Set<String>> neighbors = adjacency(true);
        Set<String> visited = new HashSet<>();
        List<Set<String>> components = new ArrayList<>();
        for (String id : nodes.keySet()) {
            if (!visited.add(id)) {
                continue;
            }
            Set<String> component = new LinkedHashSet<>();
            Deque<String> stack = new ArrayDeque<>();
            stack.push(id);
            while (!stack.isEmpty()) {
                String current = stack.pop();
                component.add(current);
                for (String neighbor : neighbors.getOrDefault(current, Set.of())) {
                    if (visited.add(neighbor)) {
                        stack.push(neighbor);
                    }
                }
            }
            components.add(component);
        }
        return components;
    }

    private Map<String, Set<String>> adjacency(boolean undirected) {
        Map<String, Set<String>> neighbors = new HashMap<>();
        for (Edge edge : edges.values()) {
            if (!matchesById(edge.getStart()) || !matchesById(edge.getEnd())) {
                continue;
            }
            String from = edge.getStartNode();
            String to = edge.getEndNode();
            neighbors.computeIfAbsent(from, id -> new LinkedHashSet<>()).add(to);
            if (undirected) {
                neighbors.computeIfAbsent(to, id -> new LinkedHashSet<>()).add(from);
            }
        }
        return neighbors;
    }

    /** Validates records. External endpoint references are permitted. */
    public ValidationResult validateGraph() {
        List<String> errors = new ArrayList<>();
        for (Node node : nodes.values()) {
            for (String error : node.validate().errors()) {
                errors.add("Node '" + node.getId() + "': " + error);
            }
        }
        for (Edge edge : edges.values()) {
            for (String error : edge.validate().errors()) {
                errors.add("Edge " + edge.getUniqueId() + ": " + error);
            }
        }
        return new ValidationResult(errors);
    }

    public String exportJson() {
        return exportJson(true, null);
    }

    public String exportJson(int indent) {
        return exportJson(true, indent);
    }

    public String exportJson(boolean includeMetadata) {
        return exportJson(includeMetadata, null);
    }

    public String exportJson(boolean includeMetadata, Integer indent) {
        return Json.write(payload(includeMetadata && sourceKind != null), indent);
    }

    public boolean exportToFile(Path file) {
        return exportToFile(file, true, null);
    }

    /** Writes a JSON file or a ZIP containing payload.json, based on the file extension. */
    public boolean exportToFile(Path file, boolean includeMetadata, Integer indent) {
        if (isZip(file)) {
            return exportZip(file, Map.of("payload.json", this), includeMetadata, indent);
        }
        try {
            Files.writeString(file, exportJson(includeMetadata, indent));
            return true;
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    public static boolean exportZip(Path file, Map<String, OpenGraph> payloads) {
        return exportZip(file, payloads, true, null);
    }

    public static boolean exportZip(Path file, Map<String, OpenGraph> payloads,
                                    boolean includeMetadata, Integer indent) {
        return GraphArchive.write(file, payloads, includeMetadata, indent);
    }

    /** The map form always includes a metadata.source_kind entry, which can be null. */
    public Map<String, Object> exportToMap() {
        return payload(true);
    }

    private Map<String, Object> payload(boolean includeMetadata) {
        Map<String, Object> data = new LinkedHashMap<>();
        Map<String, Object> graph = new LinkedHashMap<>();
        graph.put("nodes", new ArrayList<>(nodes.values().stream().map(Node::toMap).toList()));
        graph.put("edges", new ArrayList<>(edges.values().stream().map(Edge::toMap).toList()));
        data.put("graph", graph);
        if (includeMetadata) {
            data.put("metadata", new LinkedHashMap<>(Collections.singletonMap("source_kind", sourceKind)));
        }
        return data;
    }

    /**
     * Imports and merges a JSON payload. Malformed JSON throws IllegalArgumentException.
     * A well-formed payload with invalid graph data returns false.
     */
    public boolean importFromJson(String json) {
        Object parsed = Json.parse(json);
        return parsed instanceof Map<?, ?> data && importFromMap(data);
    }

    /** Reads each named payload independently, preserving its source kind. */
    public static Map<String, OpenGraph> loadZip(Path file) throws IOException {
        return GraphArchive.read(file);
    }

    /** Merges valid JSON or compatible ZIP members into this graph. */
    public boolean importFromFile(Path file) {
        try {
            if (isZip(file)) {
                OpenGraph incoming = mergeArchive(loadZip(file));
                if (incoming == null) {
                    return false;
                }
                merge(incoming);
                return true;
            }
            try (var reader = Files.newBufferedReader(file)) {
                return Json.parse(reader) instanceof Map<?, ?> data && importFromMap(data);
            }
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
    }

    static boolean isZip(Path file) {
        return file.toString().toLowerCase(Locale.ROOT).endsWith(".zip");
    }

    private static OpenGraph mergeArchive(Map<String, OpenGraph> payloads) {
        OpenGraph combined = new OpenGraph(payloads.values().iterator().next().getSourceKind());
        for (OpenGraph graph : payloads.values()) {
            if (!Objects.equals(combined.sourceKind, graph.sourceKind)
                    || !Collections.disjoint(combined.nodes.keySet(), graph.nodes.keySet())
                    || !Collections.disjoint(combined.edges.keySet(), graph.edges.keySet())) {
                return null;
            }
            combined.merge(graph);
        }
        return combined;
    }

    /**
     * Merges a complete payload and replaces the source kind.
     * A rejected payload leaves the current graph untouched.
     */
    public boolean importFromMap(Map<?, ?> data) {
        if (data == null || !(data.get("graph") instanceof Map<?, ?> graph)
                || !(graph.get("nodes") instanceof List<?> nodeRecords)
                || !(graph.get("edges") instanceof List<?> edgeRecords)) {
            return false;
        }
        OpenGraph incoming = new OpenGraph();
        if (data.containsKey("metadata")) {
            if (!(data.get("metadata") instanceof Map<?, ?> metadata)
                    || metadata.keySet().stream().anyMatch(key -> !"source_kind".equals(key))) {
                return false;
            }
            Object value = metadata.get("source_kind");
            if (value != null && !(value instanceof String)) {
                return false;
            }
            incoming.sourceKind = (String) value;
        }
        for (Object record : nodeRecords) {
            if (!(record instanceof Map<?, ?> map) || !incoming.addNodeWithoutValidation(Node.fromMap(map))) {
                return false;
            }
        }
        for (Object record : edgeRecords) {
            if (!(record instanceof Map<?, ?> map) || !incoming.addEdgeWithoutValidation(Edge.fromMap(map))) {
                return false;
            }
        }
        merge(incoming);
        return true;
    }

    private void merge(OpenGraph incoming) {
        nodes.putAll(incoming.nodes);
        edges.putAll(incoming.edges);
        sourceKind = incoming.sourceKind;
    }

    /** Clears nodes and edges while retaining the source kind. */
    public void clear() {
        nodes.clear();
        edges.clear();
    }

    public int size() {
        return nodes.size() + edges.size();
    }

    @Override
    public String toString() {
        return "OpenGraph[nodes=" + nodes.size() + ", edges=" + edges.size() + ", sourceKind=" + sourceKind + "]";
    }

    private record EdgeKey(Endpoint start, Endpoint end, String kind) {
        EdgeKey(Edge edge) {
            this(edge.getStart(), edge.getEnd(), edge.getKind());
        }
    }
}
