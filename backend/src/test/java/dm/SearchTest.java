package dm;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.*;
import java.util.*;
import static dm.DemoFiles.JSON;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "DM_TEST_POSTGRES", matches = "1")
class SearchTest {
    private final org.springframework.jdbc.datasource.DriverManagerDataSource source = new DriverManagerDataSource(
            "jdbc:postgresql://127.0.0.1:" + System.getenv("DM_PORT") + "/memory",
            "dm_app", System.getenv("DM_APP_PASSWORD"));
    private final JdbcStore store = new JdbcStore(new JdbcTemplate(source),
            new TransactionTemplate(new DataSourceTransactionManager(source)));

    @Test
    void postgresAndSemanticRecallAt5UseTheSameQueries() throws Exception {
        String tenant = UUID.randomUUID().toString();
        JsonNode root = JSON.readTree(Files.readString(Path.of("../fixtures/ai/eval.json")));
        for (JsonNode document : root.get("search").get("documents")) {
            importDecision(tenant, document);
        }
        int postgresHits = 0;
        int semanticHits = 0;
        int relevant = 0;
        for (JsonNode query : root.get("search").get("queries")) {
            String q = query.get("q").asString();
            var wanted = new HashSet<String>();
            query.get("relevant").forEach(id -> wanted.add(id.asString()));
            relevant += wanted.size();
            var postgres = store.searchDecisions(tenant, q).stream().map(row -> (String) row.get("id")).toList();
            var semantic = SearchEngine.rank(store.decisionDocuments(tenant), q).stream()
                    .map(row -> (String) row.get("id")).toList();
            postgresHits += postgres.stream().filter(wanted::contains).count();
            semanticHits += semantic.stream().filter(wanted::contains).count();
            assertEquals(0, store.searchDecisions(UUID.randomUUID().toString(), q).size());
        }
        assertEquals(5, relevant);
        assertEquals(2, postgresHits);
        assertEquals(5, semanticHits);
    }

    private void importDecision(String tenant, JsonNode document) {
        String id = document.get("id").asString();
        String text = document.get("text").asString();
        var card = JSON.createObjectNode().put("id", id).put("version", 1).put("owner", "owner")
                .put("choice", document.get("choice").asString()).put("reason", text)
                .put("source", "source-" + id).put("quote", text).put("reviewOn", "2026-08-05");
        store.once(tenant, "analyst", "import", "import-" + id, Commands.hash(text), () -> {
            store.insertEvidence(tenant, "source-" + id, text, Commands.hash(text));
            store.insertDraft(tenant, card);
            store.audit(tenant, "analyst", "import", id, 1);
            return "{}";
        });
        new Commands(store, tenant, "owner").approve(id, 1, "approve-" + id);
    }
}
