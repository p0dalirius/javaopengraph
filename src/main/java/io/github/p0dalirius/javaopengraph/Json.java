package io.github.p0dalirius.javaopengraph;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.json.JsonWriteFeature;
import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Json {
    // Match the reference Python interpreter's default integer conversion limit.
    static final int MAX_INTEGER_DIGITS = 4_300;
    static final int MAX_NUMBER_LENGTH = MAX_INTEGER_DIGITS + 1;
    private static final ObjectMapper MAPPER = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder().maxNumberLength(MAX_NUMBER_LENGTH).build())
                    .build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonWriteFeature.ESCAPE_NON_ASCII)
            .addModule(new SimpleModule().addDeserializer(Number.class, new JsonNumberDeserializer()))
            .build();

    private Json() {
    }

    static Object parse(String json) {
        try {
            return MAPPER.readValue(json, Object.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Invalid JSON", e);
        }
    }

    static Object parse(Reader reader) throws IOException {
        return MAPPER.readValue(reader, Object.class);
    }

    static Object parseArchiveMember(InputStream stream) throws IOException {
        try (var buffered = new BufferedInputStream(stream)) {
            buffered.mark(4);
            byte[] prefix = buffered.readNBytes(4);
            buffered.reset();
            if (prefix.length >= 3 && prefix[0] == (byte) 0xef
                    && prefix[1] == (byte) 0xbb && prefix[2] == (byte) 0xbf) {
                buffered.skipNBytes(3);
            }
            // Use a reporting decoder so malformed UTF-8 cannot become a different valid string.
            try (var reader = new InputStreamReader(buffered, detectCharset(prefix).newDecoder())) {
                return parse(reader);
            }
        }
    }

    private static Charset detectCharset(byte[] prefix) {
        if (prefix.length == 4) {
            int header = ByteBuffer.wrap(prefix).getInt();
            if (header == 0x0000feff || header == 0xfffe0000) {
                return Charset.forName("UTF-32");
            }
            if ((header >>> 16) == 0xfeff || (header >>> 16) == 0xfffe) {
                return StandardCharsets.UTF_16;
            }
            // An OpenGraph JSON object starts with ASCII whitespace or an opening brace.
            if ((header >>> 16) == 0) {
                return Charset.forName("UTF-32BE");
            }
            if ((header & 0x00ffffff) == 0) {
                return Charset.forName("UTF-32LE");
            }
            if (prefix[0] == 0) {
                return StandardCharsets.UTF_16BE;
            }
            if (prefix[1] == 0) {
                return StandardCharsets.UTF_16LE;
            }
        }
        return StandardCharsets.UTF_8;
    }

    static String write(Object data, Integer indent) {
        ObjectWriter writer = MAPPER.writer();
        if (indent != null) {
            DefaultIndenter indenter = new DefaultIndenter(" ".repeat(Math.max(indent, 0)), "\n");
            writer = writer.with(new DefaultPrettyPrinter()
                    .withObjectIndenter(indenter).withArrayIndenter(indenter));
        }
        try {
            return writer.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Could not serialize JSON", e);
        }
    }

    private static Object copy(Object value, Set<Object> ancestors) {
        if (value instanceof Map<?, ?> map) {
            return copyMap(map, ancestors);
        }
        if (value instanceof List<?> list) {
            enter(list, ancestors);
            try {
                List<Object> result = new ArrayList<>(list.size());
                for (Object item : list) {
                    result.add(copy(item, ancestors));
                }
                return result;
            } finally {
                ancestors.remove(list);
            }
        }
        if (value == null || Properties.primitiveCategory(value) != null) {
            return value;
        }
        throw new IllegalArgumentException("Expected a JSON value, got " + value.getClass().getName());
    }

    /** Detach an extension definition from caller-provided JSON containers. */
    static Map<String, Object> copyMap(Map<?, ?> map) {
        return copyMap(map, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static Map<String, Object> copyMap(Map<?, ?> map, Set<Object> ancestors) {
        enter(map, ancestors);
        try {
            Map<String, Object> result = new LinkedHashMap<>();
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("JSON object keys must be strings");
                }
                result.put(key, copy(entry.getValue(), ancestors));
            }
            return result;
        } finally {
            ancestors.remove(map);
        }
    }

    private static void enter(Object container, Set<Object> ancestors) {
        if (!ancestors.add(container)) {
            throw new IllegalArgumentException("JSON containers cannot reference themselves");
        }
        if (ancestors.size() > MAPPER.getFactory().streamWriteConstraints().getMaxNestingDepth()) {
            throw new IllegalArgumentException("JSON containers exceed the maximum nesting depth");
        }
    }

    private static final class JsonNumberDeserializer extends JsonDeserializer<Number> {
        @Override
        public Number deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            return switch (parser.currentToken()) {
                case VALUE_NUMBER_INT -> parser.getNumberValue();
                case VALUE_NUMBER_FLOAT -> {
                    BigDecimal decimal = parser.getDecimalValue();
                    // BigDecimal discards the sign on zero. Python uses it in edge keys.
                    if (decimal.signum() == 0 && parser.getText().startsWith("-")) {
                        yield -0.0;
                    }
                    yield decimal;
                }
                default -> (Number) context.handleUnexpectedToken(Number.class, parser);
            };
        }
    }
}
