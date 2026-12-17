package dm;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import static dm.DemoFiles.*;
import static dm.ReviewEngine.*;

@Repository
class JdbcStore implements Commands.Store {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    JdbcStore(JdbcTemplate db, TransactionTemplate tx) {
        this.db = db;
        this.tx = tx;
    }

    public String once(String tenant, String actor, String operation, String key, String hash, Supplier<String> work) {
        if (key.isBlank() || tenant.isBlank() || actor.isBlank()) throw new IllegalArgumentException("Missing identity");
        return tx.execute(status -> {
            db.queryForObject("select set_config('dm.tenant', ?, true)", String.class, tenant);
            // Serialize equal keys even when the first transaction has not inserted its response yet.
            db.queryForObject("select pg_advisory_xact_lock(hashtextextended(?,0))", Object.class,
                    Commands.json(List.of(tenant, actor, operation, key)));
            var prior = db.queryForList("""
                    select body_hash, response::text as body from requests
                    where tenant_id=? and actor_id=? and operation=? and key=?
                    """, tenant, actor, operation, key);
            if (!prior.isEmpty()) {
                if (!hash.equals(prior.getFirst().get("body_hash"))) throw new IllegalStateException("Key conflict");
                return (String) prior.getFirst().get("body");
            }
            String response = work.get();
            return db.queryForObject("""
                    insert into requests(tenant_id,actor_id,operation,key,body_hash,response)
                    values (?,?,?,?,?,?::jsonb) returning response::text
                    """, String.class, tenant, actor, operation, key, hash, response);
        });
    }

    public void insert(String tenant, Draft draft, String sha) {
        var c = draft.card();
        String id = c.get("id").asText();
        int version = c.get("version").asInt();
        db.update("insert into evidence(tenant_id,id,body,sha256) values (?,?,?,?)", tenant, SOURCE, draft.body(), sha);
        db.update("insert into decisions(tenant_id,id,owner_id,current_version) values (?,?,?,?)",
                tenant, id, c.get("owner").asText(), version);
        db.update("""
                insert into decision_versions(tenant_id,decision_id,version,snapshot,source_id,review_on,rule_version)
                values (?,?,?,?::jsonb,?,?,?)
                """, tenant, id, version, c.toString(), SOURCE, LocalDate.parse(c.get("reviewOn").asText()), RULE);
    }

    public boolean approve(String tenant, String actor, String id, int version) {
        return db.update("""
                update decision_versions v set approved_by=?, approved_at=now()
                from decisions d where d.tenant_id=v.tenant_id and d.id=v.decision_id
                  and d.current_version=v.version and d.owner_id=?
                  and v.tenant_id=? and v.decision_id=? and v.version=? and v.approved_at is null
                """, actor, actor, tenant, id, version) == 1;
    }

    public JsonNode approved(String tenant, Batch batch) {
        String snapshot = db.queryForObject("""
                select snapshot::text from decision_versions where tenant_id=? and decision_id=?
                and version=? and approved_at is not null
                """, String.class, tenant, batch.id(), batch.version());
        try {
            return JSON.readTree(snapshot);
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public void save(String tenant, Batch batch, String hash, UUID id, Review review, String response) {
        var batchId = UUID.randomUUID();
        db.update("""
                insert into batches(tenant_id,id,decision_id,version,period,input_hash,case_id) values (?,?,?,?,?,?,?)
                """, tenant, batchId, batch.id(), batch.version(), YearMonth.parse(batch.month()).atDay(1), hash, batch.name());
        for (Row row : batch.rows()) {
            var result = review.results().stream().filter(r -> r.code().equals(row.code())).findFirst().orElseThrow();
            db.update("""
                    insert into observations(tenant_id,batch_id,line_no,code,unit,raw_value,value,source,validation_error)
                    values (?,?,?,?,?,?,?,?,?)
                    """, tenant, batchId, row.line(), row.code(), row.unit(), row.value(), result.actual(),
                    row.source(), result.error());
        }
        db.update("""
                insert into reviews(tenant_id,id,batch_id,rule_version,results,status) values (?,?,?,?,?::jsonb,?)
                """, tenant, id, batchId, RULE, response, review.status());
    }

    public void audit(String tenant, String actor, String action, String id, int version) {
        db.update("insert into audit_events(tenant_id,actor_id,action,entity_id,version) values (?,?,?,?,?)",
                tenant, actor, action, id, version);
    }
}
