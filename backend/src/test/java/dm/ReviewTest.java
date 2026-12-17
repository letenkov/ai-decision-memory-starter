package dm;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;
import static dm.DemoFiles.*;
import static dm.ReviewEngine.*;
import static org.junit.jupiter.api.Assertions.*;

class ReviewTest {
    private final DemoFiles files = new DemoFiles(Path.of("../fixtures"));

    @ParameterizedTest
    @ValueSource(strings = {"T01","T02","T03","T04","T05","T06","T07","T08"})
    void reference(String name) throws Exception {
        var card = files.draft().card();
        var batch = files.batch(name);
        assertEquals(card.get("id").asText(), batch.id());
        assertEquals(card.get("version").asInt(), batch.version());
        assertEquals(card.get("period").asText(), batch.month());
        var result = evaluate(List.of(JSON.convertValue(card.get("metrics"), Metric[].class)), batch.rows());
        var expected = Files.readAllLines(Path.of("../fixtures/expected.csv"));
        var header = List.of(expected.getFirst().split(","));
        var oracle = expected.stream().filter(s -> s.startsWith(name + ",")).findFirst().orElseThrow().split(",");
        assertEquals(oracle[4], result.status());
        assertEquals(3, result.results().size());
        for (var r : result.results()) assertEquals(oracle[header.indexOf(r.code())], r.status());
        var cost = result.results().getFirst();
        switch (name) {
            case "T01" -> assertEquals(new BigDecimal("12.00"), cost.savingPercent());
            case "T04" -> {
                assertEquals("MISSING", cost.error());
                assertNull(cost.savingPercent());
            }
            case "T05" -> assertEquals("PERCENT", result.results().get(1).error());
            case "T07" -> assertEquals("UNIT", cost.error());
            case "T08" -> {
                assertEquals("DUPLICATE", cost.error());
                assertEquals(List.of(22,23), cost.lines());
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"COUNT,1.2,x,FRACTION","COUNT,1,' ',SOURCE","RUB,-1,x,NUMBER",
            "RUB,NaN,x,NUMBER","RUB,Infinity,x,NUMBER","RUB,'',x,NUMBER"})
    void invalid(String unit, String raw, String source, String error) {
        var m = new Metric("a", unit, "LTE", BigDecimal.ONE, BigDecimal.TEN);
        var r = evaluate(List.of(m), List.of(new Row(2,"a",unit,raw,source))).results().getFirst();
        assertEquals("UNKNOWN", r.status());
        assertEquals(error, r.error());
        assertNull(r.savingPercent());
    }

    @Test
    void precision() {
        var m = new Metric("a","RUB","LTE", BigDecimal.ONE, BigDecimal.ZERO);
        var rows = List.of(new Row(2,"a","RUB","1.00000000000000000001","x"));
        var r = evaluate(List.of(m), rows).results().getFirst();
        assertEquals("MISSED", r.status());
        assertNull(r.savingPercent());
        var base = new Metric("a","RUB","LTE", BigDecimal.ONE, new BigDecimal("32"));
        assertEquals(new BigDecimal("96.88"), evaluate(List.of(base),
                List.of(new Row(2,"a","RUB","1","x"))).results().getFirst().savingPercent());
        assertThrows(IllegalArgumentException.class, () -> evaluate(List.of(m),
                List.of(new Row(2,"other","RUB","1","x"))));
    }

    @ParameterizedTest
    @CsvSource({"source,../001.md","quote,other","reviewOn,2026-07-31","approvedOn,2026-02-29",
            "extra,x","owner,' '","period,2026-13"})
    void rejectCard(String field, String value) throws Exception {
        var draft = files.draft();
        ((ObjectNode) draft.card()).put(field, value);
        assertThrows(RuntimeException.class, () -> validate(draft.card(), draft.body()));
    }

    @Test
    void nestedValidation() throws Exception {
        var d = files.draft();
        var m = (ObjectNode) d.card().at("/metrics/1");
        m.put("code","cost");
        assertThrows(IllegalArgumentException.class, () -> validate(d.card(), d.body()));
        m.put("code","sla").remove("baseline");
        assertThrows(IllegalArgumentException.class, () -> validate(d.card(), d.body()));
        m.putNull("baseline");
        ((ObjectNode) d.card().at("/assumptions/0")).put("metric","absent");
        assertThrows(IllegalArgumentException.class, () -> validate(d.card(), d.body()));
    }

    @Test
    void symlinkRejected(@org.junit.jupiter.api.io.TempDir Path root) throws Exception {
        Files.createSymbolicLink(root.resolve("observations.csv"), Path.of("../fixtures/observations.csv").toRealPath());
        assertThrows(IllegalArgumentException.class, () -> new DemoFiles(root).batch("T01"));
        assertThrows(IllegalArgumentException.class, () -> files.batch("T09"));
    }
}
