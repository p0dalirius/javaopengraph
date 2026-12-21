package io.github.p0dalirius.javaopengraph;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** A single equality criterion for a property-matched endpoint. */
public record PropertyMatcher(String key, Object value, String operator) {
    public PropertyMatcher(String key, Object value) {
        this(key, value, "equals");
    }

    public ValidationResult validate() {
        List<String> errors = new ArrayList<>();
        if (key == null || key.isEmpty()) {
            errors.add("Property matcher requires a non-empty key");
        }
        if (!"equals".equals(operator)) {
            errors.add("Property matcher operator must be 'equals'");
        }
        if (Properties.primitiveCategory(value) == null) {
            errors.add("Property matcher value must be a finite JSON primitive");
        }
        return new ValidationResult(errors);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("key", key);
        data.put("operator", operator);
        data.put("value", value instanceof BigDecimal decimal ? asDecimalToken(decimal) : value);
        return data;
    }

    static PropertyMatcher fromMap(Map<?, ?> data) {
        if (!(data.get("key") instanceof String key)
                || !(data.get("operator") instanceof String operator) || !data.containsKey("value")) {
            throw new IllegalArgumentException("Property matcher requires key, operator, and value");
        }
        return new PropertyMatcher(key, data.get("value"), operator);
    }

    // Keep integer and decimal matchers distinct, as the Python graph keys do.
    Object identityValue() {
        if (Properties.primitiveCategory(value) != Properties.PrimitiveCategory.NUMBER) {
            return value;
        }
        if (value instanceof Float || value instanceof Double || value instanceof BigDecimal) {
            if (!(value instanceof BigDecimal) && Double.compare(((Number) value).doubleValue(), -0.0) == 0) {
                return -0.0;
            }
            BigDecimal decimal = value instanceof BigDecimal number ? number : new BigDecimal(value.toString());
            return asDecimalToken(decimal.stripTrailingZeros());
        }
        return value instanceof BigInteger ? value : BigInteger.valueOf(((Number) value).longValue());
    }

    private static BigDecimal asDecimalToken(BigDecimal decimal) {
        return decimal.scale() == 0 ? decimal.setScale(1) : decimal;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof PropertyMatcher matcher
                && Objects.equals(key, matcher.key)
                && Objects.equals(operator, matcher.operator)
                && Objects.equals(identityValue(), matcher.identityValue());
    }

    @Override
    public int hashCode() {
        return Objects.hash(key, operator, identityValue());
    }
}
