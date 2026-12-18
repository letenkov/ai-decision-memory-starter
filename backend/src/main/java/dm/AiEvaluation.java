package dm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.util.*;

final class AiEvaluation {
    private AiEvaluation() {}

    static String run(Path fixtures) throws java.io.IOException {
        var root = DemoFiles.JSON.readTree(Files.readString(fixtures.resolve("ai/eval.json")));
        var extraction = DemoFiles.JSON.createObjectNode();
        int correct = 0;
        int predicted = 0;
        int expected = 0;
        int recalled = 0;
        int cited = 0;
        for (JsonNode test : root.get("extraction")) {
            String text = test.has("fixture")
                    ? Files.readString(fixtures.resolve(test.get("fixture").asText())) : test.get("text").asText();
            var result = new LocalAiGateway().extract("eval-source", 1, text).data();
            var claims = new HashMap<String, JsonNode>();
            for (JsonNode claim : result.get("claims")) {
                if (!claim.get("value").isNull()) {
                    predicted++;
                    boolean quote = !claim.get("quote").isNull() && text.contains(claim.get("quote").asText());
                    if (quote) cited++;
                    String field = claim.get("field").asText();
                    if (test.get("expected").has(field)
                            && Objects.equals(test.get("expected").get(field), claim.get("value"))) correct++;
                    claims.putIfAbsent(field, claim);
                }
            }
            for (var entry : test.get("expected").properties()) {
                if (!entry.getValue().isNull()) {
                    expected++;
                    JsonNode claim = claims.get(entry.getKey());
                    if (claim != null && Objects.equals(entry.getValue(), claim.get("value"))) recalled++;
                }
            }
        }
        extraction.set("precision", fraction(correct, predicted));
        extraction.set("recall", fraction(recalled, expected));
        extraction.set("citations", fraction(cited, predicted));

        int postgresHits = 0;
        int semanticHits = 0;
        int relevant = 0;
        for (JsonNode query : root.get("search").get("queries")) {
            String q = query.get("q").asText();
            var wanted = new HashSet<String>();
            query.get("relevant").forEach(id -> wanted.add(id.asText()));
            relevant += wanted.size();
            var documents = new ArrayList<Map<String, Object>>();
            for (JsonNode document : root.get("search").get("documents")) {
                var row = new LinkedHashMap<String, Object>();
                row.put("id", document.get("id").asText());
                row.put("version", document.get("version").asInt());
                row.put("choice", document.get("choice").asText());
                row.put("text", document.get("text").asText());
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
        output.put("version", root.get("version").asText()).put("provider", "local");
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
