package io.github.p0dalirius.javaopengraph;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Mutable properties shared by nodes and edges. Array values are stored as immutable lists. */
public final class Properties {
    private final Map<String, Object> values = new LinkedHashMap<>();

    public Properties() {
    }

    public Properties(Map<String, ?> properties) {
        properties.forEach(this::setProperty);
    }

    public void setProperty(String key, Object value) {
        if (key == null) {
            throw new IllegalArgumentException("Property key must be a string");
        }
        if (value instanceof List<?> list) {
            value = new ArrayList<>(list);
        }
        if (!isValidPropertyValue(value)) {
            throw new IllegalArgumentException("Property '" + key
                    + "' must be a finite JSON primitive or a homogeneous list of primitives");
        }
        values.put(key, value instanceof List<?> list ? List.copyOf(list) : value);
    }

    public Object getProperty(String key) {
        return values.get(key);
    }

    public Object getProperty(String key, Object defaultValue) {
        return values.getOrDefault(key, defaultValue);
    }

    public void removeProperty(String key) {
        values.remove(key);
    }

    public boolean hasProperty(String key) {
        return values.containsKey(key);
    }

    public Map<String, Object> getAllProperties() {
        return toMap();
    }

    public Map<String, Object> toMap() {
        return new LinkedHashMap<>(values);
    }

    public Set<String> keys() {
        return toMap().keySet();
    }

    public Set<Map.Entry<String, Object>> items() {
        return toMap().entrySet();
    }

    public void clear() {
        values.clear();
    }

    public int size() {
        return values.size();
    }

    public boolean isEmpty() {
        return values.isEmpty();
    }

    public ValidationResult validate() {
        return new ValidationResult(List.of());
    }

    public static boolean isValidPropertyValue(Object value) {
        if (!(value instanceof List<?> list)) {
            return primitiveCategory(value) != null;
        }
        if (list.isEmpty()) {
            return true;
        }
        PrimitiveCategory category = primitiveCategory(list.get(0));
        return category != null && list.stream().allMatch(item -> primitiveCategory(item) == category);
    }

    static Properties fromMapValue(Object value) {
        Properties properties = new Properties();
        if (value != null) {
            if (!(value instanceof Map<?, ?> map)) {
                throw new IllegalArgumentException("Properties must be an object or null");
            }
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("Property key must be a string");
                }
                properties.setProperty(key, entry.getValue());
            }
        }
        return properties;
    }

    static PrimitiveCategory primitiveCategory(Object value) {
        if (value instanceof String) {
            return PrimitiveCategory.STRING;
        }
        if (value instanceof Boolean) {
            return PrimitiveCategory.BOOLEAN;
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long
                || (value instanceof BigInteger integer && integer.abs().toString().length() <= Json.MAX_INTEGER_DIGITS)
                || (value instanceof BigDecimal decimal && decimal.scale() > Integer.MIN_VALUE
                        && Double.isFinite(decimal.doubleValue()) && decimal.toString().length() <= Json.MAX_NUMBER_LENGTH)
                || (value instanceof Double number && Double.isFinite(number))
                || (value instanceof Float number && Float.isFinite(number))) {
            return PrimitiveCategory.NUMBER;
        }
        return null;
    }

    enum PrimitiveCategory {
        STRING, BOOLEAN, NUMBER
    }

    @Override
    public String toString() {
        return "Properties" + values;
    }
}
