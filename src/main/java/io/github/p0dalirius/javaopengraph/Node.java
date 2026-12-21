package io.github.p0dalirius.javaopengraph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An OpenGraph node, identified by its immutable ID. */
public final class Node {
    public static final int MAX_KINDS = 3;

    private final String id;
    private final List<String> kinds;
    private final Properties properties;

    public Node(String id) {
        this(id, List.of());
    }

    public Node(String id, List<String> kinds) {
        this(id, kinds, null);
    }

    public Node(String id, List<String> kinds, Properties properties) {
        if (id == null || id.isEmpty()) {
            throw new IllegalArgumentException("Node ID cannot be empty");
        }
        this.kinds = kinds == null ? new ArrayList<>() : new ArrayList<>(kinds);
        if (this.kinds.size() > MAX_KINDS) {
            throw new IllegalArgumentException("Node can have at most " + MAX_KINDS + " kinds");
        }
        this.id = id;
        this.properties = properties == null ? new Properties() : properties;
    }

    public String getId() {
        return id;
    }

    /** The kinds in their original order, with the primary kind first. */
    public List<String> getKinds() {
        return Collections.unmodifiableList(kinds);
    }

    public Properties getProperties() {
        return properties;
    }

    public boolean addKind(String kind) {
        if (hasKind(kind)) {
            return true;
        }
        if (kinds.size() >= MAX_KINDS) {
            return false;
        }
        kinds.add(kind);
        return true;
    }

    public void removeKind(String kind) {
        kinds.remove(kind);
    }

    public boolean hasKind(String kind) {
        return kinds.contains(kind);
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
        data.put("id", id);
        data.put("kinds", new ArrayList<>(kinds));
        data.put("properties", properties.toMap());
        return data;
    }

    /** Parses a node record, returning null if it is invalid. */
    public static Node fromMap(Map<?, ?> data) {
        if (data == null || !(data.get("id") instanceof String id)
                || !(data.get("kinds") instanceof List<?> rawKinds)) {
            return null;
        }
        List<String> kinds = new ArrayList<>();
        for (Object rawKind : rawKinds) {
            if (!(rawKind instanceof String kind)) {
                return null;
            }
            kinds.add(kind);
        }
        try {
            Node node = new Node(id, kinds, Properties.fromMapValue(data.get("properties")));
            return node.validate().isValid() ? node : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public ValidationResult validate() {
        List<String> errors = new ArrayList<>();
        if (id.indexOf(':') >= 0) {
            errors.add("Node ID cannot contain a colon");
        }
        for (int index = 0; index < kinds.size(); index++) {
            Object value = kinds.get(index);
            if (!(value instanceof String kind)) {
                errors.add("Kind at index " + index + " must be a string");
            } else if (Edge.hasReservedKindPrefix(kind)) {
                errors.add("Kind at index " + index + " must not use the reserved 'tag_' prefix");
            }
        }
        if (properties.hasProperty("objectid")) {
            errors.add("Node properties cannot contain the reserved key 'objectid'");
        }
        errors.addAll(properties.validate().errors());
        return new ValidationResult(errors);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Node node && id.equals(node.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return "Node[id=" + id + ", kinds=" + kinds + ", properties=" + properties + "]";
    }
}
