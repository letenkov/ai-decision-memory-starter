package dm;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.*;
import static dm.DemoFiles.*;
import static dm.ReviewEngine.*;

final class Api {
    private final Commands.Store db;
    private final Auth.Principal principal;

    Api(Commands.Store db, Auth.Principal principal) {
        this.db = db;
        this.principal = principal;
    }

    String evidence(JsonNode body, String key) {
        String id = text(body, "id");
        String text = text(body, "text");
        return db.once(principal.tenant(), principal.actor(), "evidence", key,
                Commands.hash(Commands.json(body)), () -> {
                    db.insertEvidence(principal.tenant(), id, text, Commands.hash(text));
                    return Commands.json(Map.of("id", id, "text", text));
                });
    }

    String submit(JsonNode card, String key) {
        return db.once(principal.tenant(), principal.actor(), "import", key,
                Commands.hash(Commands.json(card)), () -> {
                    JsonNode source = card.get("source");
                    if (source == null || !source.isTextual()) throw new IllegalArgumentException("Invalid decision schema");
                    String body = db.evidenceBody(principal.tenant(), source.asText());
                    if (body == null) throw new IllegalArgumentException("Unknown source");
                    try {
                        DemoFiles.validateCard(card, body);
                    } catch (java.io.IOException e) {
                        throw new IllegalStateException("Schema unavailable", e);
                    }
                    db.insertDraft(principal.tenant(), card);
                    db.audit(principal.tenant(), principal.actor(), "import",
                            card.get("id").asText(), card.get("version").asInt());
                    return Commands.json(card);
                });
    }

    String get(String id) {
        return Commands.json(owned(id).get("snapshot"));
    }

    String approve(String id, JsonNode body, String key) {
        int expected = positiveInt(body, "expectedVersion");
        return db.once(principal.tenant(), principal.actor(), "approve", key,
                Commands.hash(Commands.json(List.of(id, expected))), () -> {
                    var current = owned(id);
                    ownerOnly(current);
                    if (current.get("version").asInt() != expected) throw new IllegalStateException("Stale version");
                    if (current.get("approved").asBoolean()) throw new IllegalStateException("Already approved");
                    if (!db.approve(principal.tenant(), principal.actor(), id, expected))
                        throw new IllegalStateException("Approval conflict");
                    db.audit(principal.tenant(), principal.actor(), "approve", id, expected);
                    return Commands.json(db.current(principal.tenant(), id).get("snapshot"));
                });
    }

    String review(String id, JsonNode body, String key) {
        int version = positiveInt(body, "version");
        String period = field(body, "period");
        if (!period.matches("[0-9]{4}-(0[1-9]|1[0-2])$")) throw new IllegalArgumentException("Invalid period");
        JsonNode rows = body.get("rows");
        if (rows == null || !rows.isArray() || rows.isEmpty())
            throw new ApiException(400, "FORMAT", "rows must be a nonempty array");
        var list = new ArrayList<Row>();
        for (int i = 0; i < rows.size(); i++) {
            JsonNode row = rows.get(i);
            list.add(new Row(i + 1, field(row, "code"), field(row, "unit"),
                    field(row, "value"), field(row, "source")));
        }
        if (db.current(principal.tenant(), id) == null)
            throw new ApiException(404, "NOT_FOUND", "Decision not found");
        var batch = new Batch(key, id, version, period, List.copyOf(list));
        return new Commands(db, principal.tenant(), principal.actor()).review(batch, key);
    }

    String lesson(String id, JsonNode body, String key) {
        String reviewId = text(body, "reviewId");
        String text = text(body, "text");
        UUID review;
        try {
            review = UUID.fromString(reviewId);
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "FORMAT", "reviewId must be a UUID");
        }
        return db.once(principal.tenant(), principal.actor(), "lesson", key,
                Commands.hash(Commands.json(List.of(id, reviewId, text))), () -> {
                    var current = owned(id);
                    ownerOnly(current);
                    String decision = db.reviewDecision(principal.tenant(), review);
                    if (!id.equals(decision)) throw new IllegalArgumentException("Unknown review");
                    db.insertLesson(principal.tenant(), UUID.randomUUID(), review, text, principal.actor());
                    db.audit(principal.tenant(), principal.actor(), "lesson", id, current.get("version").asInt());
                    return Commands.json(Map.of("reviewId", reviewId, "text", text));
                });
    }

    String registry(String owner, String dueBefore) {
        LocalDate due = dueBefore == null ? null : date(dueBefore);
        return Commands.json(db.registry(principal.tenant(), owner, due));
    }

    String calendar(String on) {
        LocalDate date = on == null ? LocalDate.now(java.time.ZoneOffset.UTC) : date(on);
        return Commands.json(db.calendar(principal.tenant(), date));
    }

    String audit(String id) {
        owned(id);
        return Commands.json(db.audit(principal.tenant(), id));
    }

    String search(String q) {
        if (q.isBlank()) throw new IllegalArgumentException("Blank q");
        return Commands.json(db.searchLessons(principal.tenant(), q));
    }

    private static LocalDate date(String value) {
        try {
            return LocalDate.parse(value);
        } catch (java.time.format.DateTimeParseException e) {
            throw new ApiException(400, "FORMAT", "Invalid date");
        }
    }

    private JsonNode owned(String id) {
        var current = db.current(principal.tenant(), id);
        if (current == null) throw new ApiException(404, "NOT_FOUND", "Decision not found");
        return current;
    }

    private void ownerOnly(JsonNode current) {
        if (!current.get("owner").asText().equals(principal.actor()))
            throw new ApiException(403, "FORBIDDEN", "Only the decision owner");
    }

    private static String field(JsonNode body, String name) {
        JsonNode node = body.get(name);
        if (node == null || !node.isTextual())
            throw new ApiException(400, "FORMAT", "Field " + name + " must be a string");
        return node.asText();
    }

    private static String text(JsonNode body, String name) {
        String value = field(body, name);
        if (value.isBlank()) throw new IllegalArgumentException("Blank " + name);
        return value;
    }

    private static int positiveInt(JsonNode body, String name) {
        JsonNode node = body.get(name);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < 1)
            throw new ApiException(400, "FORMAT", "Field " + name + " must be a positive integer");
        return node.intValue();
    }
}
