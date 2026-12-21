package io.github.p0dalirius.javaopengraph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** A structured OpenGraph extension definition and its payload validation rules. */
public final class ExtensionDefinition {
    private static final Pattern VERSION = Pattern.compile(
            "v(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)\\.(?:0|[1-9][0-9]*)"
                    + "(?:-([0-9A-Za-z-]++(?:\\.[0-9A-Za-z-]++)*+))?"
                    + "(?:\\+[0-9A-Za-z-]++(?:\\.[0-9A-Za-z-]++)*+)?");
    private static final Pattern INVALID_PRERELEASE = Pattern.compile("(?:^|\\.)0[0-9]+(?:\\.|$)");
    private static final Pattern COLOR = Pattern.compile("#(?:[0-9a-fA-F]{3}|[0-9a-fA-F]{6})");
    private static final Pattern BLANK = Pattern.compile("[\\p{javaWhitespace}\\p{IsWhite_Space}]*+");
    private static final Set<String> REQUIRED_SECTIONS = Set.of("schema", "node_kinds", "relationship_kinds");
    private static final List<String> OPTIONAL_SECTIONS = List.of("environments", "relationship_findings");

    private final Map<String, Object> definition;

    public ExtensionDefinition(Map<String, ?> schema, List<? extends Map<String, ?>> nodeKinds,
                               List<? extends Map<String, ?>> relationshipKinds) {
        this(schema, nodeKinds, relationshipKinds, null, null);
    }

    public ExtensionDefinition(Map<String, ?> schema, List<? extends Map<String, ?>> nodeKinds,
                               List<? extends Map<String, ?>> relationshipKinds,
                               List<? extends Map<String, ?>> environments) {
        this(schema, nodeKinds, relationshipKinds, environments, null);
    }

    public ExtensionDefinition(Map<String, ?> schema, List<? extends Map<String, ?>> nodeKinds,
                               List<? extends Map<String, ?>> relationshipKinds,
                               List<? extends Map<String, ?>> environments,
                               List<? extends Map<String, ?>> relationshipFindings) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("schema", schema);
        fields.put("node_kinds", nodeKinds);
        fields.put("relationship_kinds", relationshipKinds);
        if (environments != null) {
            fields.put("environments", environments);
        }
        if (relationshipFindings != null) {
            fields.put("relationship_findings", relationshipFindings);
        }
        definition = Json.copyMap(fields);
    }

    private ExtensionDefinition(Map<?, ?> data) {
        definition = Json.copyMap(data);
    }

    public static ExtensionDefinition fromMap(Map<?, ?> data) {
        if (data == null || !data.keySet().containsAll(REQUIRED_SECTIONS)
                || data.keySet().stream().anyMatch(key -> !(key instanceof String)
                        || (!REQUIRED_SECTIONS.contains(key) && !OPTIONAL_SECTIONS.contains(key)))) {
            throw new IllegalArgumentException("Invalid extension definition fields");
        }
        for (String section : OPTIONAL_SECTIONS) {
            if (data.containsKey(section) && !(data.get(section) instanceof List<?>)) {
                throw new IllegalArgumentException(section + " must be an array");
            }
        }
        return new ExtensionDefinition(data);
    }

    public static ExtensionDefinition fromJson(String json) {
        if (Json.parse(json) instanceof Map<?, ?> data) {
            return fromMap(data);
        }
        throw new IllegalArgumentException("Extension definition must be an object");
    }

    public Map<String, Object> toMap() {
        return Json.copyMap(definition);
    }

    public String exportJson() {
        return exportJson(null);
    }

    public String exportJson(Integer indent) {
        ValidationResult result = validate();
        if (!result.isValid()) {
            throw new IllegalArgumentException(String.join("; ", result.errors()));
        }
        return Json.write(definition, indent);
    }

    public ValidationResult validate() {
        if (!(definition.get("schema") instanceof Map<?, ?> schema)) {
            return new ValidationResult(List.of("schema must be an object"));
        }
        List<String> errors = new ArrayList<>();
        for (String field : List.of("name", "display_name", "version", "namespace")) {
            requireNonBlank(schema, field, "schema", errors);
        }
        if (schema.get("version") instanceof String version && !BLANK.matcher(version).matches()) {
            var match = VERSION.matcher(version);
            if (!match.matches() || (match.group(1) != null && INVALID_PRERELEASE.matcher(match.group(1)).find())) {
                errors.add("schema.version must use the vMAJOR.MINOR.PATCH format");
            }
        }
        String prefix = schema.get("namespace") + "_";
        if (Edge.hasReservedKindPrefix(prefix)) {
            errors.add("schema.namespace uses the reserved tag prefix");
        }

        Set<String> names = new HashSet<>();
        Set<String> nodeNames = new HashSet<>();
        validateKinds("node_kinds", prefix, names, nodeNames, errors);
        validateKinds("relationship_kinds", prefix, names, nodeNames, errors);
        validateEnvironments(nodeNames, names, errors);

        if (definition.get("relationship_findings") instanceof List<?> findings
                && findings.stream().anyMatch(item -> !(item instanceof Map<?, ?>))) {
            errors.add("relationship_findings must be an array of objects");
        }
        return new ValidationResult(errors);
    }

    private void validateKinds(String section, String prefix, Set<String> names,
                               Set<String> nodeNames, List<String> errors) {
        if (!(definition.get(section) instanceof List<?> kinds)) {
            errors.add(section + " must be an array");
            return;
        }
        boolean nodes = section.equals("node_kinds");
        if (nodes && kinds.isEmpty()) {
            errors.add("node_kinds requires at least one node kind");
        }
        for (int index = 0; index < kinds.size(); index++) {
            String path = section + "[" + index + "]";
            if (!(kinds.get(index) instanceof Map<?, ?> kind)) {
                errors.add(path + " must be an object");
                continue;
            }

            Object rawName = kind.get("name");
            if (!(rawName instanceof String name) || !name.startsWith(prefix)
                    || BLANK.matcher(name).region(prefix.length(), name.length()).matches()) {
                errors.add(path + ".name must start with '" + prefix + "' and have a suffix");
            } else if (!names.add(name)) {
                errors.add(path + ".name '" + name + "' is already declared");
            } else if (nodes) {
                nodeNames.add(name);
            }

            checkType(kind, "description", String.class, "a string", path, errors);
            checkType(kind, "info", Map.class, "an object", path, errors);
            if (nodes) {
                requireNonBlank(kind, "display_name", path, errors);
                checkType(kind, "is_display_kind", Boolean.class, "a boolean", path, errors);
                checkType(kind, "icon", String.class, "a string", path, errors);
                if (kind.containsKey("color") && (!(kind.get("color") instanceof String color)
                        || !COLOR.matcher(color).matches())) {
                    errors.add(path + ".color must be a #RGB or #RRGGBB color");
                }
            } else {
                if (rawName instanceof String name && Edge.validateKind(name) != null) {
                    errors.add(path + ".name is not a valid edge kind");
                }
                checkType(kind, "is_traversable", Boolean.class, "a boolean", path, errors);
            }
        }
    }

    private void validateEnvironments(Set<String> nodeNames, Set<String> kindNames, List<String> errors) {
        if (!(definition.get("environments") instanceof List<?> environments)) {
            return;
        }
        Set<String> seen = new HashSet<>();
        for (int index = 0; index < environments.size(); index++) {
            String path = "environments[" + index + "]";
            if (!(environments.get(index) instanceof Map<?, ?> environment)) {
                errors.add(path + " must be an object");
                continue;
            }
            if (!(environment.get("environment_kind") instanceof String kind) || !nodeNames.contains(kind)) {
                errors.add(path + ".environment_kind must name a declared node kind");
            } else if (!seen.add(kind)) {
                errors.add(path + ".environment_kind '" + kind + "' is already declared");
            }
            requireNonBlank(environment, "source_kind", path, errors);
            if (kindNames.contains(environment.get("source_kind"))) {
                errors.add(path + ".source_kind conflicts with a declared kind");
            }
            if (!(environment.get("principal_kinds") instanceof List<?> principals)
                    || principals.stream().anyMatch(principal -> !nodeNames.contains(principal))) {
                errors.add(path + ".principal_kinds must be an array of declared node kinds");
            }
        }
    }

    private static void requireNonBlank(Map<?, ?> fields, String field, String path, List<String> errors) {
        if (!(fields.get(field) instanceof String value) || BLANK.matcher(value).matches()) {
            errors.add(path + "." + field + " must be a non-empty string");
        }
    }

    private static void checkType(Map<?, ?> fields, String field, Class<?> type, String typeName,
                                  String path, List<String> errors) {
        if (fields.containsKey(field) && !type.isInstance(fields.get(field))) {
            errors.add(path + "." + field + " must be " + typeName);
        }
    }

    public ValidationResult validateGraph(OpenGraph graph) {
        return validateGraph(graph, false);
    }

    /** Checks declared kinds and, optionally, Enterprise environment references. */
    public ValidationResult validateGraph(OpenGraph graph, boolean enterprise) {
        ValidationResult definitionResult = validate();
        if (!definitionResult.isValid()) {
            return definitionResult;
        }
        ValidationResult graphResult = graph.validateGraph();
        if (!graphResult.isValid()) {
            return graphResult;
        }

        Set<String> nodeNames = namesIn("node_kinds");
        Set<String> relationshipNames = namesIn("relationship_kinds");
        Set<String> knownNodeKinds = new HashSet<>(nodeNames);
        knownNodeKinds.add(graph.getSourceKind());
        for (Map<?, ?> environment : recordsIn("environments")) {
            knownNodeKinds.add((String) environment.get("source_kind"));
        }
        String prefix = ((Map<?, ?>) definition.get("schema")).get("namespace") + "_";
        List<String> errors = new ArrayList<>();
        for (Node node : graph.getNodes()) {
            if (Collections.disjoint(nodeNames, node.getKinds())) {
                errors.add("Node '" + node.getId() + "' requires a declared extension kind");
            }
            for (String kind : node.getKinds()) {
                if (kind.startsWith(prefix) && !knownNodeKinds.contains(kind)) {
                    errors.add("Node '" + node.getId() + "' uses undeclared extension kind '" + kind + "'");
                }
            }
        }
        for (Edge edge : graph.getEdges()) {
            if (!relationshipNames.contains(edge.getKind())) {
                errors.add("Edge kind '" + edge.getKind() + "' is not declared by the extension");
            }
            for (Endpoint endpoint : List.of(edge.getStart(), edge.getEnd())) {
                String kind = endpoint.kind();
                if (kind.startsWith(prefix) && !knownNodeKinds.contains(kind)) {
                    errors.add("Edge endpoint kind '" + kind + "' is not declared");
                }
            }
        }
        if (enterprise) {
            validateEnvironmentLinks(graph, errors);
        }
        return new ValidationResult(errors);
    }

    private void validateEnvironmentLinks(OpenGraph graph, List<String> errors) {
        List<Map<?, ?>> environments = recordsIn("environments");
        if (environments.isEmpty()) {
            errors.add("Enterprise validation requires an environment definition");
            return;
        }
        Set<String> environmentKinds = new HashSet<>();
        Map<String, Set<String>> targetsByPrincipal = new HashMap<>();
        for (Map<?, ?> environment : environments) {
            String kind = (String) environment.get("environment_kind");
            environmentKinds.add(kind);
            for (Object principal : (List<?>) environment.get("principal_kinds")) {
                targetsByPrincipal.computeIfAbsent((String) principal, value -> new HashSet<>()).add(kind);
            }
        }
        for (Node node : graph.getNodes()) {
            Set<String> allowedKinds = new HashSet<>();
            for (String kind : node.getKinds()) {
                allowedKinds.addAll(targetsByPrincipal.getOrDefault(kind, Set.of()));
            }
            if (!Collections.disjoint(node.getKinds(), environmentKinds)) {
                allowedKinds.addAll(environmentKinds);
                Object collected = node.getProperty("collected");
                if (collected != null && !(collected instanceof Boolean)) {
                    errors.add("Environment node '" + node.getId() + "' requires boolean collected");
                }
            }
            if (!allowedKinds.isEmpty()) {
                Object environmentId = node.getProperty("environmentid");
                Node target = environmentId instanceof String id ? graph.getNodeById(id) : null;
                if (target == null || Collections.disjoint(allowedKinds, target.getKinds())) {
                    errors.add("Node '" + node.getId()
                            + "' requires environmentid referencing a declared environment node");
                }
            }
        }
    }

    private Set<String> namesIn(String section) {
        Set<String> names = new HashSet<>();
        for (Map<?, ?> item : recordsIn(section)) {
            names.add((String) item.get("name"));
        }
        return names;
    }

    /** Used after validation has established the shape of the section. */
    private List<Map<?, ?>> recordsIn(String section) {
        List<Map<?, ?>> records = new ArrayList<>();
        if (definition.get(section) instanceof List<?> list) {
            for (Object item : list) {
                records.add((Map<?, ?>) item);
            }
        }
        return records;
    }
}
