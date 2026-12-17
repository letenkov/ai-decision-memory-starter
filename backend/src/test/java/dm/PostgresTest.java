package dm;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "DM_TEST_POSTGRES", matches = "1")
class PostgresTest {
    private final DriverManagerDataSource source = new DriverManagerDataSource(
            "jdbc:postgresql://127.0.0.1:" + System.getenv("DM_PORT") + "/memory",
            "dm_app", System.getenv("DM_APP_PASSWORD"));
    private final JdbcTemplate db = new JdbcTemplate(source);
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    private final JdbcStore store = new JdbcStore(db,tx);
    private final DemoFiles files = new DemoFiles(Path.of("../fixtures"));
    private final String tenant = UUID.randomUUID().toString();
    private final Commands analyst = new Commands(store,tenant,"analyst");
    private final Commands owner = new Commands(store,tenant,"Руководитель закупок");
    private static final String ID = "DM-2026-001";

    private void scoped(Runnable work) {
        tx.executeWithoutResult(status -> {
            db.queryForObject("select set_config('dm.tenant',?,true)",String.class,tenant);
            work.run();
        });
    }

    private int count(String table) {
        return db.queryForObject("select count(*) from " + table, Integer.class);
    }

    @Test
    void isolation() throws Exception {
        String other = UUID.randomUUID().toString();
        new Commands(store,other,"analyst").importDemo(files.draft(),"key");
        analyst.importDemo(files.draft(),"key");
        owner.approve(ID,1,"approve");
        scoped(() -> {
            assertEquals(1,count("decisions"));
            assertEquals(1,count("evidence"));
            assertEquals(0,db.queryForObject("select count(*) from decision_versions where tenant_id=?",Integer.class,other));
            assertEquals(0,db.update("update decision_versions set approved_at=now(),approved_by='x' where tenant_id=?",other));
        });
        assertThrows(DataAccessException.class, () -> scoped(() ->
                db.update("insert into evidence values (?, 'forbidden','body','hash',now())",other)));
        new Commands(store,other,"Руководитель закупок").approve(ID,1,"approve");
    }

    @Test
    void rollbackAfterWritingEvidence() throws Exception {
        var d = files.draft();
        ((com.fasterxml.jackson.databind.node.ObjectNode) d.card()).put("version",2);
        assertThrows(DataAccessException.class, () -> analyst.importDemo(d,"retry"));
        scoped(() -> {
            for (var table : new String[]{"evidence","decisions","decision_versions","requests","audit_events"})
                assertEquals(0,count(table));
        });
        analyst.importDemo(files.draft(),"retry");
    }

    @Test
    void approvalRaceAndProtection() throws Exception {
        analyst.importDemo(files.draft(),"draft");
        assertThrows(IllegalStateException.class, () -> analyst.approve(ID,1,"denied"));
        assertThrows(IllegalStateException.class, () -> owner.approve(ID,2,"stale"));
        var gate = new CyclicBarrier(2);
        Callable<Integer> attempt = () -> {
            try {
                return tx.execute(status -> {
                    db.queryForObject("select txid_current()", Long.class);
                    try {
                        gate.await(10, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                    owner.approve(ID,1,UUID.randomUUID().toString());
                    return 1;
                });
            } catch (IllegalStateException conflict) {
                assertEquals("Approval conflict", conflict.getMessage());
                return 0;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var a = pool.submit(attempt);
            var b = pool.submit(attempt);
            assertEquals(1,a.get(20,TimeUnit.SECONDS) + b.get(20,TimeUnit.SECONDS));
        }
        assertThrows(IllegalStateException.class, () -> owner.approve(ID,1,"again"));
        scoped(() -> {
            assertEquals(2,count("audit_events"));
            assertEquals(0,db.update("update decision_versions set approved_by='x'"));
        });
        for (String sql : new String[]{"update decision_versions set snapshot='{}'", "delete from decision_versions",
                "update audit_events set action='x'", "delete from audit_events"})
            assertThrows(DataAccessException.class, () -> scoped(() -> db.update(sql)));
    }

    @Test
    void repeatAndConflict() throws Exception {
        var d = files.draft();
        assertEquals(analyst.importDemo(d,"draft"),analyst.importDemo(d,"draft"));
        assertThrows(DataAccessException.class, () -> analyst.review(files.batch("T01"),"review"));
        assertEquals(owner.approve(ID,1,"a"),owner.approve(ID,1,"a"));
        var b = files.batch("T01");
        assertEquals(analyst.review(b,"review"),analyst.review(b,"review"));
        assertThrows(IllegalStateException.class, () -> analyst.review(files.batch("T02"),"review"));
        assertThrows(IllegalArgumentException.class, () -> analyst.review(
                new DemoFiles.Batch(b.name(),ID,1,"2026-06",b.rows()),"month"));
        scoped(() -> {
            assertEquals(1,count("reviews"));
            assertEquals(3,count("observations"));
            assertEquals(3,count("requests"));
            assertEquals(3,count("audit_events"));
        });
    }
}
