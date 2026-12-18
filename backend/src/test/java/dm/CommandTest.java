package dm;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class CommandTest {
    @ParameterizedTest
    @CsvSource({"T01,REFUTED","T02,CONFIRMED","T04,OPEN"})
    void reviewBody(String name, String hypothesis) throws Exception {
        var files = new DemoFiles(Path.of("../fixtures"));
        var store = new RecordingStore(files.draft().card());
        var body = new Commands(store,"demo","analyst").review(files.batch(name),name);
        assertEquals(store.saved, body);
        var result = DemoFiles.JSON.readTree(body);
        assertEquals(result.get("reviewId").asText(), store.audited);
        assertEquals(hypothesis, result.at("/assumptions/0/status").asText());
        assertEquals(1, result.get("version").asInt());
        if (name.equals("T01")) assertEquals("12.00", result.at("/results/0/savingPercent").asText());
    }

    private static class RecordingStore implements Commands.Store {
        final JsonNode snapshot;
        String saved, audited;
        RecordingStore(JsonNode snapshot) { this.snapshot = snapshot; }
        public String once(String t, String a, String op, String k, String hash, Supplier<String> work) {
            return work.get();
        }
        public void insert(String t, DemoFiles.Draft d, String hash) { fail(); }
        public void insertEvidence(String t, String id, String body, String sha) { fail(); }
        public String evidenceBody(String t, String id) { return fail(); }
        public void insertDraft(String t, JsonNode card) { fail(); }
        public JsonNode current(String t, String id) { return fail(); }
        public String reviewDecision(String t, UUID reviewId) { return fail(); }
        public void insertLesson(String t, UUID id, UUID reviewId, String text, String actor) { fail(); }
        public java.util.List<java.util.Map<String, Object>> registry(String t, String owner, java.time.LocalDate dueBefore) { return fail(); }
        public java.util.List<java.util.Map<String, Object>> calendar(String t, java.time.LocalDate on) { return fail(); }
        public java.util.List<java.util.Map<String, Object>> audit(String t, String id) { return fail(); }
        public java.util.List<java.util.Map<String, Object>> searchLessons(String t, String q) { return fail(); }
        public boolean approve(String t, String actor, String id, int version) { return fail(); }
        public JsonNode approved(String t, DemoFiles.Batch b) { return snapshot; }
        public void save(String t, DemoFiles.Batch b, String hash, UUID id, ReviewEngine.Review r, String response) {
            saved = response;
        }
        public void audit(String t, String a, String action, String id, int version) { audited = id; }
    }
}
