package dm;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.util.*;

final class AiEvaluation {
    private AiEvaluation() {}

    static String run(Path fixtures) throws java.io.IOException {
        return run(fixtures, new LocalAiGateway());
    }

    static String run(Path fixtures, AiGateway gateway) throws java.io.IOException {
        var root = DemoFiles.JSON.readTree(Files.readString(fixtures.resolve("ai/eval.json")));
        var extraction = DemoFiles.JSON.createObjectNode();
        var runs = DemoFiles.JSON.createArrayNode();
        int correct = 0;
        int predicted = 0;
        int expected = 0;
        int recalled = 0;
        int cited = 0;
        int inputTokens = 0;
        int outputTokens = 0;
        long totalLatency = 0;
        String model = "";
        for (JsonNode test : root.get("extraction")) {
            String text = test.has("fixture")
                    ? Files.readString(fixtures.resolve(test.get("fixture").asString())) : test.get("text").asString();
            long started = System.nanoTime();
            var call = gateway.extract("eval-source", 1, text);
            long latency = (System.nanoTime() - started) / 1_000_000;
            var result = call.data();
            AiService.validateExtraction(result, "eval-source", text);
            totalLatency += latency;
            inputTokens += call.inputTokens();
            outputTokens += call.outputTokens();
            model = call.model();
            var run = runs.addObject().put("name", test.get("name").asString()).put("latencyMs", latency)
                    .put("inputTokens", call.inputTokens()).put("outputTokens", call.outputTokens());
            var mismatches = run.putArray("mismatches");
            var claims = new HashMap<String, JsonNode>();
            for (JsonNode claim : result.get("claims")) {
                if (!claim.get("value").isNull()) {
                    predicted++;
                    boolean quote = !claim.get("quote").isNull() && text.contains(claim.get("quote").asString());
                    if (quote) cited++;
                    String field = claim.get("field").asString();
                    JsonNode expectedValue = test.get("expected").get(field);
                    boolean matches = expectedValue != null
                            && Objects.equals(expectedValue, claim.get("value"));
                    if (matches) correct++;
                    else mismatches.addObject().put("field", field)
                            .put("expected", expectedValue == null ? null : expectedValue.asString())
                            .put("actual", claim.get("value").asString());
                    claims.putIfAbsent(field, claim);
                }
            }
            for (var entry : test.get("expected").properties()) {
                if (!entry.getValue().isNull()) {
                    expected++;
                    JsonNode claim = claims.get(entry.getKey());
                    if (claim != null && Objects.equals(entry.getValue(), claim.get("value"))) recalled++;
                    else if (claim == null) mismatches.addObject().put("field", entry.getKey())
                            .put("expected", entry.getValue().asString()).putNull("actual");
                }
            }
        }
        extraction.set("precision", fraction(correct, predicted));
        extraction.set("recall", fraction(recalled, expected));
        extraction.set("citations", fraction(cited, predicted));
        extraction.set("runs", runs);

        int postgresHits = 0;
        int semanticHits = 0;
        int relevant = 0;
        for (JsonNode query : root.get("search").get("queries")) {
            String q = query.get("q").asString();
            var wanted = new HashSet<String>();
            query.get("relevant").forEach(id -> wanted.add(id.asString()));
            relevant += wanted.size();
            var documents = new ArrayList<Map<String, Object>>();
            for (JsonNode document : root.get("search").get("documents")) {
                var row = new LinkedHashMap<String, Object>();
                row.put("id", document.get("id").asString());
                row.put("version", document.get("version").asInt());
                row.put("choice", document.get("choice").asString());
                row.put("text", document.get("text").asString());
                documents.add(row);
            }
            var lexical = documents.stream()
                    .filter(document -> ((String) document.get("text")).toLowerCase(Locale.ROOT)
                            .contains(q.toLowerCase(Locale.ROOT)))
                    .limit(5).map(document -> (String) document.get("id")).toList();
            var semantic = SearchEngine.rank(documents, q).stream().map(row -> (String) row.get("id")).toList();
            postgresHits += intersection(lexical, wanted);
            semanticHits += intersection(semantic, wanted);
        }
        var search = DemoFiles.JSON.createObjectNode();
        search.set("postgresRecallAt5", fraction(postgresHits, relevant));
        search.set("semanticRecallAt5", fraction(semanticHits, relevant));
        var output = DemoFiles.JSON.createObjectNode();
        output.put("version", root.get("version").asString()).put("provider", gateway.provider())
                .put("model", model).put("totalLatencyMs", totalLatency)
                .put("inputTokens", inputTokens).put("outputTokens", outputTokens);
        output.set("extraction", extraction);
        output.set("search", search);
        return Commands.json(output);
    }

    private static int intersection(List<String> actual, Set<String> expected) {
        return (int) actual.stream().filter(expected::contains).count();
    }

    private static ObjectNode fraction(int numerator, int denominator) {
        return DemoFiles.JSON.createObjectNode().put("numerator", numerator).put("denominator", denominator);
    }
}
