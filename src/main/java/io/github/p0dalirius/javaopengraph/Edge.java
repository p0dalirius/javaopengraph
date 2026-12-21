package io.github.p0dalirius.javaopengraph;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** A directed OpenGraph relationship with immutable endpoints and kind. */
public final class Edge {
    public static final String RESERVED_KIND_PREFIX = "tag_";
    private static final Pattern KIND_PATTERN = Pattern.compile("^[A-Za-z0-9_]+$");

    private final Endpoint start;
    private final Endpoint end;
    private final String kind;
    private final Properties properties;

    public Edge(String startNode, String endNode, String kind) {
        this(startNode, endNode, kind, null);
    }

    public Edge(String startNode, String endNode, String kind, Properties properties) {
        this(startNode, endNode, kind, properties, Endpoint.MATCH_BY_ID, Endpoint.MATCH_BY_ID);
    }

    public Edge(String startNode, String endNode, String kind, Properties properties,
                String startMatchBy, String endMatchBy) {
        this(new Endpoint(startMatchBy, startNode, "", List.of()),
                new Endpoint(endMatchBy, endNode, "", List.of()), kind, properties);
    }

    private Edge(Endpoint start, Endpoint end, String kind, Properties properties) {
        String kindError = validateKind(kind);
        if (kindError != null) {
            throw new IllegalArgumentException(kindError);
        }
        checkEndpoint(start, "start");
        checkEndpoint(end, "end");
        this.start = start;
        this.end = end;
        this.kind = kind;
        this.properties = properties == null ? new Properties() : properties;
    }

    public static Edge withEndpoints(Endpoint start, Endpoint end, String kind) {
        return withEndpoints(start, end, kind, null);
    }

    public static Edge withEndpoints(Endpoint start, Endpoint end, String kind, Properties properties) {
        return new Edge(start, end, kind, properties);
    }

    private static void checkEndpoint(Endpoint endpoint, String side) {
        if (endpoint == null) {
            throw new IllegalArgumentException("The " + side + " endpoint is required");
        }
        ValidationResult result = endpoint.validate();
        if (!result.isValid()) {
            throw new IllegalArgumentException("Invalid " + side + " endpoint: " + String.join("; ", result.errors()));
        }
    }

    public Endpoint getStart() {
        return start;
    }

    public Endpoint getEnd() {
        return end;
    }

    public String getStartNode() {
        return start.value();
    }

    public String getEndNode() {
        return end.value();
    }

    public String getStartMatchBy() {
        return start.matchBy();
    }

    public String getEndMatchBy() {
        return end.matchBy();
    }

    public String getKind() {
        return kind;
    }

    public Properties getProperties() {
        return properties;
    }

    public void setProperty(String key, Object value) {
        properties.setProperty(key, value);
    }

    public Object getProperty(String key) {
        return properties.getProperty(key);
    }

    public Object getProperty(String key, Object defaultValue) {
        return properties.getProperty(key, defaultValue);
    }

    public void removeProperty(String key) {
        properties.removeProperty(key);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", kind);
        data.put("start", start.toMap());
        data.put("end", end.toMap());
        if (!properties.isEmpty()) {
            data.put("properties", properties.toMap());
        }
        return data;
    }

    /** Parses an edge record, returning null if it is invalid. */
    public static Edge fromMap(Map<?, ?> data) {
        if (data == null || !(data.get("kind") instanceof String kind)
                || !(data.get("start") instanceof Map<?, ?> start)
                || !(data.get("end") instanceof Map<?, ?> end)) {
            return null;
        }
        try {
            return withEndpoints(Endpoint.fromMap(start), Endpoint.fromMap(end), kind,
                    Properties.fromMapValue(data.get("properties")));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** An opaque, stable identifier based on kind and complete endpoint identities. */
    public String getUniqueId() {
        return Json.write(List.of(kind, start.toMap(true), end.toMap(true)), null);
    }

    public ValidationResult validate() {
        return properties.validate();
    }

    /** Returns the validation error for a kind, or null if it is valid. */
    public static String validateKind(String kind) {
        if (kind == null || kind.isEmpty()) {
            return "Edge kind cannot be empty";
        }
        if (!KIND_PATTERN.matcher(kind).matches()) {
            return "Edge kind '" + kind + "' must match " + KIND_PATTERN.pattern();
        }
        if (hasReservedKindPrefix(kind)) {
            return "Edge kind '" + kind + "' must not use the reserved 'tag_' prefix";
        }
        return null;
    }

    static boolean hasReservedKindPrefix(String kind) {
        return kind.regionMatches(true, 0, RESERVED_KIND_PREFIX, 0, RESERVED_KIND_PREFIX.length());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Edge edge
                && kind.equals(edge.kind) && start.equals(edge.start) && end.equals(edge.end);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, start, end);
    }

    @Override
    public String toString() {
        return "Edge[kind=" + kind + ", start=" + start + ", end=" + end + ", properties=" + properties + "]";
    }
}
