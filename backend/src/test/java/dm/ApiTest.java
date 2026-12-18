package dm;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import static dm.DemoFiles.JSON;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "DM_TEST_POSTGRES", matches = "1")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ApiTest {
    private static final String A = UUID.randomUUID().toString();
    private static final String B = UUID.randomUUID().toString();
    private static final String X = UUID.randomUUID().toString();
    private static final String OWNER = "Руководитель закупок";
    private static final String ID = "DM-2026-001";

    @DynamicPropertySource
    static void tokens(DynamicPropertyRegistry registry) {
        registry.add("dm.tokens", () -> String.join(";",
                "sa:" + A + ":analyst:analyst", "so:" + A + ":" + OWNER + ":owner", "su:" + A + ":auditor:auditor",
                "ea:" + B + ":analyst:analyst", "eo:" + B + ":" + OWNER + ":owner", "eu:" + B + ":auditor:auditor",
                "xa:" + X + ":analyst:analyst", "xo:" + X + ":" + OWNER + ":owner"));
        registry.add("dm.ai.provider", () -> "local");
    }

    @Autowired
    RestTestClient http;
    @Autowired
    DataSource source;

    private ResponseEntity<String> call(String method, String path, String token, String key, String body) {
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        if (key != null) headers.set("Idempotency-Key", key);
        headers.setContentType(MediaType.APPLICATION_JSON);
        var request = http.method(HttpMethod.valueOf(method)).uri(path)
                .headers(target -> target.addAll(headers));
        var result = body == null
                ? request.exchange().expectBody(String.class).returnResult()
                : request.body(body).exchange().expectBody(String.class).returnResult();
        return ResponseEntity.status(result.getStatus()).body(result.getResponseBody());
    }

    private ResponseEntity<String> post(String path, String token, String key, Object body) {
        return call("POST", path, token, key, Commands.json(body));
    }

    private ResponseEntity<String> get(String path, String token, String... params) {
        var builder = org.springframework.web.util.UriComponentsBuilder.fromPath(path);
        for (int i = 0; i < params.length; i += 2) builder.queryParam(params[i], params[i + 1]);
        var headers = new HttpHeaders();
        if (token != null) headers.setBearerAuth(token);
        var result = http.get().uri(builder.build().encode().toUri())
                .headers(target -> target.addAll(headers))
                .exchange().expectBody(String.class).returnResult();
        return ResponseEntity.status(result.getStatus()).body(result.getResponseBody());
    }

    private JsonNode json(ResponseEntity<String> response) {
        return JSON.readTree(response.getBody());
    }

    private void expect(ResponseEntity<String> response, int status, String code) {
        assertEquals(status, response.getStatusCode().value(), response.getBody());
        if (code != null) assertEquals(code, json(response).get("code").asString(), response.getBody());
    }

    private static String minutes() throws Exception {
        return Files.readString(Path.of("../fixtures/meeting-minutes/001.md"));
    }

    private static JsonNode card(String source) throws Exception {
        var card = (tools.jackson.databind.node.ObjectNode)
                JSON.readTree(Files.readString(Path.of("../fixtures/decisions/001.json")));
        card.put("source", source);
        return card;
    }

    private static List<Map<String, String>> rows(String name) throws Exception {
        return new DemoFiles(Path.of("../fixtures")).batch(name).rows().stream()
                .map(r -> Map.of("code", r.code(), "unit", r.unit(), "value", r.value(), "source", r.source()))
                .toList();
    }

    private Map<String, Object> batch(int version, String period, Object rows) {
        return Map.of("version", version, "period", period, "rows", rows);
    }

    private int count(String tenant, String table) {
        var db = new JdbcTemplate(source);
        return new TransactionTemplate(new DataSourceTransactionManager(source)).execute(status -> {
            db.queryForObject("select set_config('dm.tenant', ?, true)", String.class, tenant);
            return db.queryForObject("select count(*) from " + table, Integer.class);
        });
    }

    @Test
    void scenario() throws Exception {
        expect(post("/api/v1/evidence", "sa", "e1", Map.of("id", "minutes-1", "text", minutes())), 200, null);
        var extraction = post("/api/v1/evidence/extraction", "sa", "ai1", Map.of("sourceId", "minutes-1", "version", 1));
        expect(extraction, 200, null);
        assertEquals("local", json(extraction).get("provider").asString());
        assertEquals("extract-v2", json(extraction).get("promptVersion").asString());
        assertEquals("Передать поддержку поставщику Б", json(extraction).at("/claims/0/value").asString());
        assertEquals(extraction.getBody(), post("/api/v1/evidence/extraction", "sa", "ai1",
                Map.of("sourceId", "minutes-1", "version", 1)).getBody());
        expect(post("/api/v1/evidence/extraction", "xa", "ai1", Map.of("sourceId", "minutes-1", "version", 1)), 404, "NOT_FOUND");
        assertEquals(1, count(A, "ai_runs"));
        assertEquals(0, count(X, "ai_runs"));
        var submitted = post("/api/v1/decisions", "sa", "d1", card("minutes-1"));
        expect(submitted, 200, null);
        assertEquals(ID, json(submitted).get("id").asString());
        assertEquals(submitted.getBody(), post("/api/v1/decisions", "sa", "d1", card("minutes-1")).getBody());
        var got = call("GET", "/api/v1/decisions/" + ID, "su", null, null);
        expect(got, 200, null);
        assertEquals("Передать поддержку поставщику Б", json(got).get("choice").asString());
        expect(post("/api/v1/decisions/" + ID + "/approval", "so", "a1", Map.of("expectedVersion", 1)), 200, null);
        var review = post("/api/v1/decisions/" + ID + "/reviews", "sa", "r1", batch(1, "2026-07", rows("T01")));
        expect(review, 200, null);
        assertEquals("PARTIAL", json(review).get("status").asString());
        assertEquals("12.00", json(review).at("/results/0/savingPercent").asString());
        assertEquals("REFUTED", json(review).at("/assumptions/0/status").asString());
        assertEquals(review.getBody(), post("/api/v1/decisions/" + ID + "/reviews", "sa", "r1",
                batch(1, "2026-07", rows("T01"))).getBody());
        String reviewId = json(review).get("reviewId").asString();
        var retrospective = post("/api/v1/decisions/" + ID + "/retrospective", "so", "retro1",
                Map.of("reviewId", reviewId));
        expect(retrospective, 200, null);
        assertEquals(3, json(retrospective).get("observations").size());
        assertEquals(0, json(retrospective).get("explanations").size());
        assertEquals("Почему метрика cost отклонилась от цели?", json(retrospective).at("/questions/0").asString());
        assertEquals(retrospective.getBody(), post("/api/v1/decisions/" + ID + "/retrospective", "so", "retro1",
                Map.of("reviewId", reviewId)).getBody());
        assertEquals(2, count(A, "ai_runs"));
        var lesson = post("/api/v1/decisions/" + ID + "/lessons", "so", "l1",
                Map.of("reviewId", reviewId, "text", "При сравнении ставок запросить расшифровку"));
        expect(lesson, 200, null);
        assertEquals(reviewId, json(lesson).get("reviewId").asString());
        assertEquals(1, count(A, "decisions"));
        assertEquals(1, count(A, "reviews"));
        assertEquals(1, count(A, "lessons"));
        var registry = call("GET", "/api/v1/decisions", "su", null, null);
        expect(registry, 200, null);
        assertEquals(1, json(registry).size());
        assertEquals(ID, json(registry).get(0).get("id").asString());
        assertTrue(json(registry).get(0).get("approved").asBoolean());
        assertEquals(1, json(get("/api/v1/decisions", "su", "owner", OWNER)).size());
        assertEquals(0, json(get("/api/v1/decisions", "su", "owner", "other")).size());
        assertEquals(0, json(get("/api/v1/decisions", "su", "dueBefore", "2026-08-04")).size());
        assertEquals(1, json(get("/api/v1/decisions", "su", "dueBefore", "2026-08-05")).size());
        var calendar = call("GET", "/api/v1/calendar?on=2026-08-06", "su", null, null);
        expect(calendar, 200, null);
        assertTrue(json(calendar).get(0).get("overdue").asBoolean());
        assertFalse(json(call("GET", "/api/v1/calendar?on=2026-08-04", "su", null, null))
                .get(0).get("overdue").asBoolean());
        var audit = call("GET", "/api/v1/decisions/" + ID + "/audit", "su", null, null);
        expect(audit, 200, null);
        assertEquals(List.of("import", "approve", "review", "retrospective", "lesson"),
                json(audit).findValues("action").stream().map(JsonNode::asString).toList());
        var found = get("/api/v1/lessons/search", "su", "q", "расшифровку");
        expect(found, 200, null);
        assertEquals(1, json(found).size());
        assertEquals(ID, json(found).get(0).get("decisionId").asString());
        assertEquals(reviewId, json(found).get(0).get("reviewId").asString());
        assertEquals(0, json(get("/api/v1/lessons/search", "xa", "q", "расшифровку")).size());
        var semantic = get("/api/v1/search/decisions", "su", "q", "сопровождение", "mode", "semantic");
        expect(semantic, 200, null);
        assertEquals("local-semantic-v1", json(semantic).get("engine").asString());
        assertEquals(ID, json(semantic).at("/results/0/id").asString());
        var postgres = get("/api/v1/search/decisions", "su", "q", "поддержку", "mode", "postgres");
        expect(postgres, 200, null);
        assertEquals("postgresql-ilike", json(postgres).get("engine").asString());
        assertEquals(ID, json(postgres).at("/results/0/id").asString());
        assertEquals(0, json(get("/api/v1/search/decisions", "xa", "q", "поддержка")).at("/results").size());
    }

    @Test
    void errors() throws Exception {
        expect(call("GET", "/api/v1/decisions/" + ID, null, null, null), 401, "UNAUTHORIZED");
        expect(call("GET", "/api/v1/decisions/" + ID, "nope", null, null), 401, "UNAUTHORIZED");
        expect(post("/api/v1/decisions", "eu", "d0", card("minutes-1")), 403, "FORBIDDEN");
        expect(post("/api/v1/evidence", "ea", "e1", Map.of("id", "minutes-1", "text", minutes())), 200, null);
        expect(post("/api/v1/evidence/extraction", "eu", "ai0", Map.of("sourceId", "minutes-1", "version", 1)), 403, "FORBIDDEN");
        expect(post("/api/v1/evidence/extraction", "ea", "ai0", Map.of("sourceId", "absent", "version", 1)), 404, "NOT_FOUND");
        expect(post("/api/v1/evidence/extraction", "ea", "bad", Map.of("sourceId", "minutes-1", "version", 0)), 400, "FORMAT");
        expect(post("/api/v1/decisions", "ea", "d1", card("minutes-1")), 200, null);
        expect(call("GET", "/api/v1/decisions/" + ID, "xa", null, null), 404, "NOT_FOUND");
        expect(post("/api/v1/decisions/" + ID + "/approval", "ea", "a0", Map.of("expectedVersion", 1)), 403, "FORBIDDEN");
        expect(post("/api/v1/decisions/" + ID + "/approval", "xo", "a0", Map.of("expectedVersion", 1)), 404, "NOT_FOUND");
        expect(post("/api/v1/decisions/" + ID + "/reviews", "ea", "r0", batch(1, "2026-07", rows("T01"))), 422, "RULE");
        expect(post("/api/v1/decisions/" + ID + "/approval", "eo", "a2", Map.of("expectedVersion", 2)), 409, "CONFLICT");
        var approved = post("/api/v1/decisions/" + ID + "/approval", "eo", "a1", Map.of("expectedVersion", 1));
        expect(approved, 200, null);
        assertEquals(approved.getBody(), post("/api/v1/decisions/" + ID + "/approval", "eo", "a1",
                Map.of("expectedVersion", 1)).getBody());
        expect(post("/api/v1/decisions/" + ID + "/approval", "eo", "a3", Map.of("expectedVersion", 1)), 409, "CONFLICT");
        expect(post("/api/v1/evidence", "ea", null, Map.of("id", "x", "text", "y")), 400, "FORMAT");
        expect(call("POST", "/api/v1/evidence", "ea", "e2", "{"), 400, "FORMAT");
        var misquoted = card("minutes-1");
        ((tools.jackson.databind.node.ObjectNode) misquoted).put("quote", "other");
        expect(post("/api/v1/decisions", "ea", "d2", misquoted), 422, "RULE");
        expect(post("/api/v1/decisions", "ea", "d3", card("absent")), 422, "RULE");
        var invalid = List.of(
                Map.of("code", "cost", "unit", "RUB", "value", "-1", "source", "x"),
                Map.of("code", "sla", "unit", "PCT", "value", "101", "source", "x"),
                Map.of("code", "incidents", "unit", "COUNT", "value", "8", "source", ""));
        var review = post("/api/v1/decisions/" + ID + "/reviews", "ea", "r1", batch(1, "2026-07", invalid));
        expect(review, 200, null);
        assertEquals("INCOMPLETE", json(review).get("status").asString());
        assertEquals("NUMBER", json(review).at("/results/0/error").asString());
        assertEquals("PERCENT", json(review).at("/results/1/error").asString());
        assertEquals("SOURCE", json(review).at("/results/2/error").asString());
        var unknown = List.of(Map.of("code", "other", "unit", "RUB", "value", "1", "source", "x"));
        expect(post("/api/v1/decisions/" + ID + "/reviews", "ea", "r2", batch(1, "2026-07", unknown)), 422, "RULE");
        expect(post("/api/v1/decisions/" + ID + "/reviews", "ea", "r3", batch(1, "2026-06", rows("T01"))), 422, "RULE");
        expect(post("/api/v1/decisions/" + ID + "/reviews", "ea", "r1", batch(1, "2026-07", rows("T01"))), 409, "CONFLICT");
        String reviewId = json(review).get("reviewId").asString();
        expect(post("/api/v1/decisions/" + ID + "/retrospective", "eu", "retro0",
                Map.of("reviewId", reviewId)), 403, "FORBIDDEN");
        expect(post("/api/v1/decisions/" + ID + "/retrospective", "xo", "retro0",
                Map.of("reviewId", reviewId)), 404, "NOT_FOUND");
        expect(post("/api/v1/decisions/" + ID + "/retrospective", "eo", "bad",
                Map.of("reviewId", "bad")), 400, "FORMAT");
        expect(post("/api/v1/decisions/" + ID + "/lessons", "ea", "l0",
                Map.of("reviewId", reviewId, "text", "x")), 403, "FORBIDDEN");
        expect(post("/api/v1/decisions/" + ID + "/lessons", "xo", "l0",
                Map.of("reviewId", reviewId, "text", "x")), 404, "NOT_FOUND");
        expect(post("/api/v1/decisions/" + ID + "/lessons", "eo", "l1",
                Map.of("reviewId", UUID.randomUUID().toString(), "text", "x")), 422, "RULE");
        var lesson = post("/api/v1/decisions/" + ID + "/lessons", "eo", "l2", Map.of("reviewId", reviewId, "text", "x"));
        expect(lesson, 200, null);
        assertEquals(lesson.getBody(), post("/api/v1/decisions/" + ID + "/lessons", "eo", "l2",
                Map.of("reviewId", reviewId, "text", "x")).getBody());
        expect(call("GET", "/api/v1/decisions/" + ID + "/audit", "xa", null, null), 404, "NOT_FOUND");
        expect(call("GET", "/api/v1/lessons/search", "eu", null, null), 400, "FORMAT");
        expect(call("GET", "/api/v1/calendar?on=bad", "eu", null, null), 400, "FORMAT");
    }
}
