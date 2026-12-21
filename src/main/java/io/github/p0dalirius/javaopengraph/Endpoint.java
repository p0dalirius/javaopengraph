package io.github.p0dalirius.javaopengraph;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** An edge endpoint resolved by ID, name, or AND-combined property matchers. */
public record Endpoint(String matchBy, String value, String kind, List<PropertyMatcher> propertyMatchers) {
    public static final String MATCH_BY_ID = "id";
    public static final String MATCH_BY_NAME = "name";
    public static final String MATCH_BY_PROPERTY = "property";

    public Endpoint {
        propertyMatchers = propertyMatchers == null ? List.of()
                : Collections.unmodifiableList(new ArrayList<>(propertyMatchers));
    }

    public static Endpoint byId(String value) {
        return byId(value, "");
    }

    public static Endpoint byId(String value, String kind) {
        return new Endpoint(MATCH_BY_ID, value, kind, List.of());
    }

    public static Endpoint byName(String value) {
        return byName(value, "");
    }

    public static Endpoint byName(String value, String kind) {
        return new Endpoint(MATCH_BY_NAME, value, kind, List.of());
    }

    public static Endpoint byProperty(List<PropertyMatcher> matchers) {
        return byProperty(matchers, "");
    }

    public static Endpoint byProperty(List<PropertyMatcher> matchers, String kind) {
        return new Endpoint(MATCH_BY_PROPERTY, "", kind, matchers);
    }

    public ValidationResult validate() {
        List<String> errors = new ArrayList<>();
        if (kind == null) {
            errors.add("Endpoint kind must be a string");
        }
        if (MATCH_BY_ID.equals(matchBy) || MATCH_BY_NAME.equals(matchBy)) {
            if (!propertyMatchers.isEmpty()) {
                errors.add("Endpoint with match_by '" + matchBy + "' cannot use property matchers");
            }
            if (value == null || value.isEmpty()) {
                errors.add("Endpoint with match_by '" + matchBy + "' requires a non-empty value");
            }
        } else if (MATCH_BY_PROPERTY.equals(matchBy)) {
            if (!"".equals(value)) {
                errors.add("Endpoint with match_by 'property' cannot use a value");
            }
            if (propertyMatchers.isEmpty()) {
                errors.add("Endpoint with match_by 'property' requires at least one property matcher");
            }
            for (Object item : propertyMatchers) {
                if (item instanceof PropertyMatcher matcher) {
                    errors.addAll(matcher.validate().errors());
                } else {
                    errors.add("Property matchers must be PropertyMatcher instances");
                }
            }
        } else {
            errors.add("Unsupported match_by '" + matchBy + "'");
        }
        return new ValidationResult(errors);
    }

    public Map<String, Object> toMap() {
        return toMap(false);
    }

    Map<String, Object> toMap(boolean canonical) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("match_by", matchBy);
        if (MATCH_BY_PROPERTY.equals(matchBy)) {
            List<Map<String, Object>> matchers = new ArrayList<>();
            for (PropertyMatcher matcher : propertyMatchers) {
                Map<String, Object> record = matcher.toMap();
                if (canonical) {
                    record.put("value", matcher.identityValue());
                }
                matchers.add(record);
            }
            data.put("property_matchers", matchers);
        } else {
            data.put("value", value);
        }
        if (kind != null && !kind.isEmpty()) {
            data.put("kind", kind);
        }
        return data;
    }

    /** Parses an endpoint record. A missing match_by defaults to ID matching. */
    public static Endpoint fromMap(Map<?, ?> data) {
        if (data == null) {
            throw new IllegalArgumentException("Endpoint must be an object");
        }
        String matchBy = readString(data, "match_by", MATCH_BY_ID);
        String kind = readString(data, "kind", "");
        Endpoint endpoint;
        if (MATCH_BY_PROPERTY.equals(matchBy)) {
            if (data.containsKey("value")) {
                throw new IllegalArgumentException("Property-matched endpoint cannot contain value");
            }
            if (!(data.get("property_matchers") instanceof List<?> records)) {
                throw new IllegalArgumentException("Endpoint property_matchers must be an array");
            }
            List<PropertyMatcher> matchers = new ArrayList<>();
            for (Object record : records) {
                if (!(record instanceof Map<?, ?> matcher)) {
                    throw new IllegalArgumentException("Property matcher must be an object");
                }
                matchers.add(PropertyMatcher.fromMap(matcher));
            }
            endpoint = byProperty(matchers, kind);
        } else {
            if (data.containsKey("property_matchers")) {
                throw new IllegalArgumentException("Only property-matched endpoints can contain property_matchers");
            }
            endpoint = new Endpoint(matchBy, readString(data, "value", ""), kind, List.of());
        }
        ValidationResult result = endpoint.validate();
        if (!result.isValid()) {
            throw new IllegalArgumentException(String.join("; ", result.errors()));
        }
        return endpoint;
    }

    private static String readString(Map<?, ?> data, String key, String fallback) {
        if (!data.containsKey(key)) {
            return fallback;
        }
        if (data.get(key) instanceof String value) {
            return value;
        }
        throw new IllegalArgumentException("Endpoint " + key + " must be a string");
    }
}
