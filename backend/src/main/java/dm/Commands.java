package dm;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;

import static dm.DemoFiles.*;
import static dm.ReviewEngine.*;

final class Commands {
    interface Store {
        String once(String tenant, String actor, String operation, String key, String hash, Supplier<String> work);
        void insert(String tenant, Draft draft, String sha);
        void insertEvidence(String tenant, String id, String body, String sha);
        String evidenceBody(String tenant, String id);
        void insertDraft(String tenant, JsonNode card);
        JsonNode current(String tenant, String id);
        String reviewDecision(String tenant, UUID reviewId);
        void insertLesson(String tenant, UUID id, UUID reviewId, String text, String actor);
        List<Map<String, Object>> registry(String tenant, String owner, LocalDate dueBefore);
        List<Map<String, Object>> calendar(String tenant, LocalDate on);
        List<Map<String, Object>> audit(String tenant, String id);
        List<Map<String, Object>> searchLessons(String tenant, String q);
        boolean approve(String tenant, String actor, String id, int version);
        JsonNode approved(String tenant, Batch batch);
        void save(String tenant, Batch batch, String hash, UUID id, Review review, String response);
        void audit(String tenant, String actor, String action, String id, int version);
    }

    private final Store db;
    private final String tenant;
    private final String actor;

    Commands(Store db, String tenant, String actor) {
        this.db = db;
        this.tenant = tenant;
        this.actor = actor;
    }

    String importDemo(Draft draft, String key) {
        var card = draft.card();
        String id = card.get("id").asText();
        int version = card.get("version").asInt();
        return db.once(tenant, actor, "import", key, hash(json(draft)), () -> {
            db.insert(tenant, draft, hash(draft.body()));
            db.audit(tenant, actor, "import", id, version);
            return json(Map.of("id", id, "version", version, "status", "DRAFT"));
        });
    }

    String approve(String id, int expected, String key) {
        return db.once(tenant, actor, "approve", key, hash(json(List.of(id, expected))), () -> {
            if (!db.approve(tenant, actor, id, expected)) throw new IllegalStateException("Approval conflict");
            db.audit(tenant, actor, "approve", id, expected);
            return json(Map.of("id", id, "version", expected, "status", "APPROVED"));
        });
    }

    String review(Batch batch, String key) {
        String digest = hash(json(batch));
        return db.once(tenant, actor, "review", key, digest, () -> {
            JsonNode card = db.approved(tenant, batch);
            if (!batch.month().equals(card.get("period").asText())) throw new IllegalArgumentException("Wrong period");
            var metrics = JSON.convertValue(card.get("metrics"), Metric[].class);
            var review = ReviewEngine.evaluate(List.of(metrics), batch.rows());
            UUID id = UUID.randomUUID();
            var output = JSON.createObjectNode().put("status", review.status());
            var results = output.putArray("results");
            for (var result : review.results()) {
                com.fasterxml.jackson.databind.node.ObjectNode row = JSON.valueToTree(result);
                if (result.savingPercent() != null) row.put("savingPercent", result.savingPercent().toPlainString());
                results.add(row);
            }
            output.put("reviewId", id.toString()).put("version", batch.version()).put("rule", RULE);
            var hypotheses = output.putArray("assumptions");
            for (var a : card.get("assumptions")) {
                var result = review.results().stream().filter(r -> r.code().equals(a.get("metric").asText()))
                        .findFirst().orElseThrow();
                hypotheses.addObject().put("metric", result.code()).put("status", switch (result.status()) {
                    case "MET" -> "CONFIRMED";
                    case "MISSED" -> "REFUTED";
                    default -> "OPEN";
                });
            }
            String body = json(output);
            db.save(tenant, batch, digest, id, review, body);
            db.audit(tenant, actor, "review", id.toString(), batch.version());
            return body;
        });
    }

    static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Serialization failed", e);
        }
    }

    static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
