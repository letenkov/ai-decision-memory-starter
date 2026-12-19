package dm;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Supplier;

@Component
final class AiService {
    static final String EXTRACT_PROMPT_VERSION = "extract-v2";
    static final String RETROSPECTIVE_PROMPT_VERSION = "retrospective-v2";

    interface Store {
        String once(String tenant, String actor, String operation, String key, String hash, Supplier<String> work);
        String evidenceBody(String tenant, String id);
        JsonNode reviewInput(String tenant, UUID reviewId);
        void saveAiRun(String tenant, UUID id, String operation, String subject, String provider, String model,
                       String promptVersion, long latencyMs, int inputTokens, int outputTokens);
        void audit(String tenant, String actor, String action, String id, int version);
        List<Map<String, Object>> decisionDocuments(String tenant);
        List<Map<String, Object>> searchDecisions(String tenant, String q);
    }

    private final Store db;
    private final AiGateway gateway;

    AiService(Store db, AiGateway gateway) {
        this.db = db;
        this.gateway = gateway;
    }

    String extract(Auth.Principal principal, JsonNode body, String key) {
        String evidenceId = text(body, "sourceId");
        int version = positiveInt(body, "version");
        String text = db.evidenceBody(principal.tenant(), evidenceId);
        if (text == null) throw new ApiException(404, "NOT_FOUND", "Evidence not found");
        return db.once(principal.tenant(), principal.actor(), "ai-extract", key,
                Commands.hash(Commands.json(List.of(evidenceId, version))), () -> {
                    long started = System.nanoTime();
                    var result = gateway.extract(evidenceId, version, text);
                    long latency = (System.nanoTime() - started) / 1_000_000;
                    validateExtraction(result.data(), evidenceId, text);
                    var response = metadata(result.data(), result, "extraction", EXTRACT_PROMPT_VERSION, latency);
                    db.saveAiRun(principal.tenant(), UUID.randomUUID(), "extraction", evidenceId,
                            gateway.provider(), result.model(), EXTRACT_PROMPT_VERSION, latency,
                            result.inputTokens(), result.outputTokens());
                    db.audit(principal.tenant(), principal.actor(), "extract", evidenceId, version);
                    return Commands.json(response);
                });
    }

    String retrospective(Auth.Principal principal, String decisionId, JsonNode body, String key) {
        UUID reviewId = uuid(body, "reviewId");
        JsonNode review = db.reviewInput(principal.tenant(), reviewId);
        if (review == null || !decisionId.equals(review.get("decisionId").asString()))
            throw new ApiException(404, "NOT_FOUND", "Review not found");
        int version = review.get("version").asInt();
        return db.once(principal.tenant(), principal.actor(), "ai-retrospective", key,
                Commands.hash(Commands.json(List.of(decisionId, reviewId.toString()))), () -> {
                    long started = System.nanoTime();
                    var result = gateway.retrospective(review);
                    long latency = (System.nanoTime() - started) / 1_000_000;
                    validateRetrospective(result.data(), review);
                    var response = metadata(result.data(), result, "retrospective",
                            RETROSPECTIVE_PROMPT_VERSION, latency);
                    response.put("reviewId", reviewId.toString());
                    response.put("decisionId", decisionId);
                    db.saveAiRun(principal.tenant(), UUID.randomUUID(), "retrospective", reviewId.toString(),
                            gateway.provider(), result.model(), RETROSPECTIVE_PROMPT_VERSION, latency,
                            result.inputTokens(), result.outputTokens());
                    db.audit(principal.tenant(), principal.actor(), "retrospective", decisionId, version);
                    return Commands.json(response);
                });
    }

    String similar(Auth.Principal principal, String q, String mode) {
        if (q.isBlank()) throw new IllegalArgumentException("Blank q");
        List<Map<String, Object>> results;
        if (mode.equals("postgres")) results = db.searchDecisions(principal.tenant(), q);
        else if (mode.equals("semantic")) results = SearchEngine.rank(db.decisionDocuments(principal.tenant()), q);
        else throw new ApiException(400, "FORMAT", "mode must be postgres or semantic");
        var response = DemoFiles.JSON.createObjectNode();
        response.put("query", q).put("mode", mode);
        response.put("engine", mode.equals("postgres") ? "postgresql-ilike" : "local-semantic-v1");
        response.set("results", DemoFiles.JSON.valueToTree(results));
        return Commands.json(response);
    }

    private ObjectNode metadata(JsonNode data, AiGateway.Result result, String operation,
                                String promptVersion, long latency) {
        if (data == null || !data.isObject()) throw invalidOutput();
        var response = (ObjectNode) data.deepCopy();
        response.put("provider", gateway.provider()).put("model", result.model())
                .put("operation", operation).put("promptVersion", promptVersion)
                .put("latencyMs", latency).put("inputTokens", result.inputTokens())
                .put("outputTokens", result.outputTokens());
        return response;
    }

    static void validateExtraction(JsonNode data, String evidenceId, String text) {
        if (data == null || !data.path("claims").isArray()) throw invalidOutput();
        for (JsonNode claim : data.get("claims")) {
            if (claim.path("field").asString().isBlank() || !evidenceId.equals(claim.path("sourceId").asString()))
                throw invalidOutput();
            JsonNode value = claim.get("value");
            JsonNode quote = claim.get("quote");
            if (value == null || !(value.isString() || value.isNull()) || quote == null
                    || !(quote.isString() || quote.isNull())) throw invalidOutput();
            if (value.isNull()) {
                if (!quote.isNull()) throw invalidOutput();
            } else if (quote.isNull() || quote.asString().isBlank() || !text.contains(quote.asString())) {
                throw new ApiException(502, "AI_OUTPUT", "Claim quote does not match the evidence");
            }
        }
    }

    static void validateRetrospective(JsonNode data, JsonNode review) {
        if (data == null || !data.path("observations").isArray() || !data.path("explanations").isArray()
                || !data.path("questions").isArray()) throw invalidOutput();
        var sources = new HashSet<String>();
        sources.add("review:" + review.get("reviewId").asString());
        for (JsonNode input : review.get("observations")) sources.add(input.get("source").asString());
        for (JsonNode fact : data.get("observations")) {
            JsonNode text = fact.get("fact");
            JsonNode source = fact.get("source");
            if (text == null || !text.isString() || text.asString().isBlank()
                    || source == null || !source.isString() || !sources.contains(source.asString()))
                throw invalidOutput();
        }
        for (JsonNode explanation : data.get("explanations")) {
            JsonNode text = explanation.get("text");
            JsonNode source = explanation.get("source");
            if (text == null || !text.isString() || text.asString().isBlank()
                    || source == null || !source.isString() || !sources.contains(source.asString()))
                throw invalidOutput();
        }
        for (JsonNode question : data.get("questions")) {
            if (!question.isString() || question.asString().isBlank()) throw invalidOutput();
        }
    }

    private static ApiException invalidOutput() {
        return new ApiException(502, "AI_OUTPUT", "Model output does not match the contract");
    }

    private static UUID uuid(JsonNode body, String name) {
        try {
            return UUID.fromString(text(body, name));
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "FORMAT", name + " must be a UUID");
        }
    }

    private static String text(JsonNode body, String name) {
        JsonNode node = body.get(name);
        if (node == null || !node.isString() || node.asString().isBlank())
            throw new ApiException(400, "FORMAT", "Field " + name + " must be a nonempty string");
        return node.asString();
    }

    private static int positiveInt(JsonNode body, String name) {
        JsonNode node = body.get(name);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToInt() || node.intValue() < 1)
            throw new ApiException(400, "FORMAT", "Field " + name + " must be a positive integer");
        return node.intValue();
    }
}
