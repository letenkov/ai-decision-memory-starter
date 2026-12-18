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
class JdbcStore implements Commands.Store, AiService.Store {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;

    JdbcStore(JdbcTemplate db, TransactionTemplate tx) {
        this.db = db;
        this.tx = tx;
    }

    public String once(String tenant, String actor, String operation, String key, String hash, Supplier<String> work) {
        if (key.isBlank() || tenant.isBlank() || actor.isBlank()) throw new IllegalArgumentException("Missing identity");
        return tx.execute(status -> {
            scope(tenant);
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
        insertEvidence(tenant, SOURCE, draft.body(), sha);
        insertDraft(tenant, draft.card());
    }

    public void insertEvidence(String tenant, String id, String body, String sha) {
        db.update("insert into evidence(tenant_id,id,body,sha256) values (?,?,?,?)", tenant, id, body, sha);
    }

    public String evidenceBody(String tenant, String id) {
        return tx.execute(status -> {
            scope(tenant);
            var rows = db.queryForList("select body from evidence where tenant_id=? and id=?", String.class, tenant, id);
            return rows.isEmpty() ? null : rows.getFirst();
        });
    }

    public void insertDraft(String tenant, JsonNode c) {
        String id = c.get("id").asText();
        int version = c.get("version").asInt();
        db.update("insert into decisions(tenant_id,id,owner_id,current_version) values (?,?,?,?)",
                tenant, id, c.get("owner").asText(), version);
        db.update("""
                insert into decision_versions(tenant_id,decision_id,version,snapshot,source_id,review_on,rule_version)
                values (?,?,?,?::jsonb,?,?,?)
                """, tenant, id, version, c.toString(), c.get("source").asText(),
                LocalDate.parse(c.get("reviewOn").asText()), RULE);
    }

    public JsonNode current(String tenant, String id) {
        return tx.execute(status -> {
            scope(tenant);
            var rows = db.queryForList("""
                    select v.snapshot::text as snapshot, d.owner_id as owner, d.current_version as version,
                           v.approved_at is not null as approved
                    from decisions d join decision_versions v
                      on v.tenant_id=d.tenant_id and v.decision_id=d.id and v.version=d.current_version
                    where d.tenant_id=? and d.id=?
                    """, tenant, id);
            if (rows.isEmpty()) return null;
            var row = rows.getFirst();
            var node = JSON.createObjectNode();
            try {
                node.set("snapshot", JSON.readTree((String) row.get("snapshot")));
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
            node.put("owner", (String) row.get("owner"));
            node.put("version", (Integer) row.get("version"));
            node.put("approved", (Boolean) row.get("approved"));
            return (JsonNode) node;
        });
    }

    public String reviewDecision(String tenant, UUID reviewId) {
        return tx.execute(status -> {
            scope(tenant);
            var rows = db.queryForList("""
                    select b.decision_id from reviews r
                    join batches b on b.tenant_id=r.tenant_id and b.id=r.batch_id
                    where r.tenant_id=? and r.id=?
                    """, String.class, tenant, reviewId);
            return rows.isEmpty() ? null : rows.getFirst();
        });
    }

    public void insertLesson(String tenant, UUID id, UUID reviewId, String text, String actor) {
        db.update("insert into lessons(tenant_id,id,review_id,text,approved_by,approved_at) values (?,?,?,?,?,now())",
                tenant, id, reviewId, text, actor);
    }

    public List<Map<String, Object>> registry(String tenant, String owner, LocalDate dueBefore) {
        return tx.execute(status -> {
            scope(tenant);
            var sql = new StringBuilder("""
                    select d.id, d.current_version as version, d.owner_id as owner,
                           v.snapshot->>'choice' as choice, v.review_on::text as "reviewOn",
                           v.approved_at is not null as approved
                    from decisions d join decision_versions v
                      on v.tenant_id=d.tenant_id and v.decision_id=d.id and v.version=d.current_version
                    where d.tenant_id=?
                    """);
            var args = new ArrayList<Object>();
            args.add(tenant);
            if (owner != null) {
                sql.append(" and d.owner_id=?");
                args.add(owner);
            }
            if (dueBefore != null) {
                sql.append(" and v.review_on<=?");
                args.add(dueBefore);
            }
            sql.append(" order by v.review_on, d.id");
            return db.queryForList(sql.toString(), args.toArray());
        });
    }

    public List<Map<String, Object>> calendar(String tenant, LocalDate on) {
        return tx.execute(status -> {
            scope(tenant);
            return db.queryForList("""
                    select d.id, v.version, v.review_on::text as "reviewOn",
                           v.approved_at is not null as approved, v.review_on < ?::date as overdue
                    from decisions d join decision_versions v
                      on v.tenant_id=d.tenant_id and v.decision_id=d.id and v.version=d.current_version
                    where d.tenant_id=? order by v.review_on, d.id
                    """, on, tenant);
        });
    }

    public List<Map<String, Object>> audit(String tenant, String id) {
        return tx.execute(status -> {
            scope(tenant);
            return db.queryForList("""
                    select actor_id as actor, action, entity_id as "entityId", version, timestamp::text as at
                    from audit_events
                    where tenant_id=? and (entity_id=? or entity_id in (
                        select r.id::text from reviews r
                        join batches b on b.tenant_id=r.tenant_id and b.id=r.batch_id
                        where b.tenant_id=? and b.decision_id=?))
                    order by timestamp, id
                    """, tenant, id, tenant, id);
        });
    }

    public List<Map<String, Object>> searchLessons(String tenant, String q) {
        String pattern = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return tx.execute(status -> {
            scope(tenant);
            return db.queryForList("""
                    select l.id::text as id, l.review_id::text as "reviewId", b.decision_id as "decisionId",
                           l.text, l.approved_by as "approvedBy", l.approved_at::text as "approvedAt"
                    from lessons l
                    join reviews r on r.tenant_id=l.tenant_id and r.id=l.review_id
                    join batches b on b.tenant_id=r.tenant_id and b.id=r.batch_id
                    where l.tenant_id=? and l.approved_by is not null and l.text ilike ? escape '\\'
                    order by l.approved_at desc
                    """, tenant, pattern);
        });
    }

    public JsonNode reviewInput(String tenant, UUID reviewId) {
        return tx.execute(status -> {
            scope(tenant);
            var rows = db.queryForList("""
                    select r.results::text as results, b.decision_id as "decisionId", b.version
                    from reviews r join batches b on b.tenant_id=r.tenant_id and b.id=r.batch_id
                    where r.tenant_id=? and r.id=?
                    """, tenant, reviewId);
            if (rows.isEmpty()) return null;
            try {
                var result = (com.fasterxml.jackson.databind.node.ObjectNode)
                        JSON.readTree((String) rows.getFirst().get("results"));
                result.put("decisionId", (String) rows.getFirst().get("decisionId"));
                result.put("version", (Integer) rows.getFirst().get("version"));
                var observations = db.queryForList("""
                        select o.code, o.unit, o.source, o.raw_value as "rawValue", o.validation_error as error
                        from observations o where o.tenant_id=? and o.batch_id=(
                            select batch_id from reviews where tenant_id=? and id=?
                        ) order by o.line_no
                        """, tenant, tenant, reviewId);
                result.set("observations", JSON.valueToTree(observations));
                return result;
            } catch (java.io.IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    public void saveAiRun(String tenant, UUID id, String operation, String subject, String provider, String model,
                          String promptVersion, long latencyMs, int inputTokens, int outputTokens) {
        db.update("""
                insert into ai_runs(tenant_id,id,operation,subject_id,provider,model,prompt_version,
                    latency_ms,input_tokens,output_tokens) values (?,?,?,?,?,?,?,?,?,?)
                """, tenant, id, operation, subject, provider, model, promptVersion,
                latencyMs, inputTokens, outputTokens);
    }

    public List<Map<String, Object>> decisionDocuments(String tenant) {
        return tx.execute(status -> {
            scope(tenant);
            return db.queryForList("""
                    select d.id, d.current_version as version, v.snapshot->>'choice' as choice,
                           concat_ws(' ', v.snapshot->>'choice', v.snapshot->>'reason', v.snapshot->>'quote',
                               coalesce((select string_agg(l.text, ' ') from lessons l
                                   join reviews r on r.tenant_id=l.tenant_id and r.id=l.review_id
                                   join batches b on b.tenant_id=r.tenant_id and b.id=r.batch_id
                                   where l.tenant_id=d.tenant_id and b.decision_id=d.id
                                     and l.approved_by is not null), '')) as text
                    from decisions d join decision_versions v
                      on v.tenant_id=d.tenant_id and v.decision_id=d.id and v.version=d.current_version
                    where d.tenant_id=? and v.approved_at is not null order by d.id
                    """, tenant);
        });
    }

    public List<Map<String, Object>> searchDecisions(String tenant, String q) {
        String pattern = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return tx.execute(status -> {
            scope(tenant);
            return db.queryForList("""
                    select d.id, d.current_version as version, v.snapshot->>'choice' as choice, 1.0::float as score
                    from decisions d join decision_versions v
                      on v.tenant_id=d.tenant_id and v.decision_id=d.id and v.version=d.current_version
                    where d.tenant_id=? and v.approved_at is not null and concat_ws(' ',
                               v.snapshot->>'choice', v.snapshot->>'reason', v.snapshot->>'quote',
                               coalesce((select string_agg(l.text, ' ') from lessons l
                                   join reviews r on r.tenant_id=l.tenant_id and r.id=l.review_id
                                   join batches b on b.tenant_id=r.tenant_id and b.id=r.batch_id
                                   where l.tenant_id=d.tenant_id and b.decision_id=d.id
                                     and l.approved_by is not null), '')) ilike ? escape '\\'
                    order by d.id limit 5
                    """, tenant, pattern);
        });
    }

    private void scope(String tenant) {
        db.queryForObject("select set_config('dm.tenant', ?, true)", String.class, tenant);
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
