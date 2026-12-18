package dm;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.*;
import tools.jackson.databind.json.JsonMapper;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

import static dm.ReviewEngine.*;

final class DemoFiles {
    static final ObjectMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    static final String SOURCE = "meeting-minutes/001.md";
    private final Path root;

    DemoFiles(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    private Path allowed(String name) throws IOException {
        Path file = root.resolve(name);
        if (Files.isSymbolicLink(root) || !file.toRealPath().equals(root.toRealPath().resolve(name)))
            throw new IllegalArgumentException("Invalid fixture path");
        return file;
    }

    record Draft(JsonNode card, String body) {}
    record Batch(String name, String id, int version, String month, List<Row> rows) {}

    Draft draft() throws IOException {
        var card = JSON.readTree(Files.readString(allowed("decisions/001.json")));
        var body = Files.readString(allowed(SOURCE));
        validate(card, body);
        return new Draft(card, body);
    }

    static void validate(JsonNode card, String body) throws IOException {
        validateCard(card, body);
        check(SOURCE.equals(card.get("source").asString()), "Unregistered source");
    }

    static void validateCard(JsonNode card, String body) throws IOException {
        try (var schema = DemoFiles.class.getResourceAsStream("/decision.schema.json")) {
            check(matches(card, JSON.readTree(schema)), "Invalid decision schema");
        }
        check(body.contains(card.get("quote").asString()), "Missing quote");
        var end = YearMonth.parse(card.get("period").asString()).atEndOfMonth();
        check(LocalDate.parse(card.get("reviewOn").asString()).isAfter(end), "Invalid review date");
        var codes = new HashSet<String>();
        for (var m : card.get("metrics")) check(codes.add(m.get("code").asString()), "Duplicate metric");
        for (var a : card.get("assumptions")) check(codes.contains(a.get("metric").asString()), "Invalid reference");
    }

    // Only the keywords used by the bundled decision schema. String fields must also be nonblank.
    private static boolean matches(JsonNode value, JsonNode schema) {
        if (schema.has("oneOf")) {
            int count = 0;
            for (var s : schema.get("oneOf")) if (matches(value, s)) count++;
            return count == 1;
        }
        if (schema.has("enum")) {
            for (var item : schema.get("enum")) if (value.equals(item)) return true;
            return false;
        }
        return switch (schema.get("type").asString()) {
            case "object" -> {
                if (!value.isObject()) yield false;
                for (var key : schema.get("required")) if (!value.has(key.asString())) yield false;
                for (var field : value.properties()) {
                    var child = schema.get("properties").get(field.getKey());
                    if (child == null || !matches(field.getValue(), child)) yield false;
                }
                yield true;
            }
            case "array" -> {
                if (!value.isArray() || value.size() < schema.get("minItems").asInt()) yield false;
                for (var item : value) if (!matches(item, schema.get("items"))) yield false;
                yield true;
            }
            case "integer" -> value.isIntegralNumber() && value.canConvertToInt()
                    && value.intValue() >= schema.get("minimum").asInt();
            case "null" -> value.isNull();
            case "string" -> {
                if (!value.isString() || value.asString().isBlank()) yield false;
                String text = value.asString();
                if (schema.has("format")) LocalDate.parse(text);
                yield text.length() >= schema.path("minLength").asInt()
                        && (!schema.has("pattern") || text.matches(schema.get("pattern").asString()));
            }
            default -> throw new IllegalArgumentException("Unsupported schema");
        };
    }

    Batch batch(String name) throws IOException {
        var lines = Files.readAllLines(allowed("observations.csv"));
        check(!lines.isEmpty() && lines.getFirst().equals(
                "case,decisionId,version,period,code,unit,value,source"), "Invalid header");
        var rows = new ArrayList<Row>();
        String[] first = null;
        for (int i = 1; i < lines.size(); i++) {
            String[] fields = lines.get(i).split(",", -1);
            if (!fields[0].equals(name)) continue;
            check(fields.length == 8 && !lines.get(i).contains("\""), "Expected unquoted demo CSV");
            if (first == null) first = fields;
            check(Arrays.equals(first, 1, 4, fields, 1, 4), "Mixed batch");
            rows.add(new Row(i + 1, fields[4], fields[5], fields[6], fields[7]));
        }
        check(first != null, "Unknown case");
        return new Batch(name, first[1], Integer.parseInt(first[2]), first[3], List.copyOf(rows));
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }
}
