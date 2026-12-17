package dm;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;

public final class ReviewEngine {
    public static final String RULE = "v1";
    public record Metric(String code, String unit, String op, BigDecimal target, BigDecimal baseline) {}
    public record Row(int line, String code, String unit, String value, String source) {}
    public record Result(String code, String status, String error, List<Integer> lines,
                         BigDecimal actual, BigDecimal savingPercent) {}
    public record Review(String status, List<Result> results) {}

    public static Review evaluate(List<Metric> metrics, List<Row> rows) {
        for (Row row : rows) {
            if (metrics.stream().noneMatch(m -> m.code.equals(row.code)))
                throw new IllegalArgumentException("Unknown metric");
        }
        var results = metrics.stream().map(m -> evaluateOne(m, rows.stream()
                .filter(r -> r.code.equals(m.code)).toList())).toList();
        var states = results.stream().map(Result::status).distinct().toList();
        return new Review(states.contains("UNKNOWN") ? "INCOMPLETE" :
                states.size() == 1 ? states.getFirst() : "PARTIAL", results);
    }

    private static Result evaluateOne(Metric m, List<Row> rows) {
        var lines = rows.stream().map(Row::line).toList();
        String error = validate(m, rows);
        if (error != null) return new Result(m.code, "UNKNOWN", error, lines, null, null);
        BigDecimal value = new BigDecimal(rows.getFirst().value);
        int comparison = value.compareTo(m.target);
        boolean met = switch (m.op) {
            case "LTE" -> comparison <= 0;
            case "GTE" -> comparison >= 0;
            default -> throw new IllegalArgumentException("Invalid operator");
        };
        var saving = m.baseline == null || m.baseline.signum() == 0 ? null :
                m.baseline.subtract(value).movePointRight(2).divide(m.baseline, 2, RoundingMode.HALF_UP);
        return new Result(m.code, met ? "MET" : "MISSED", null, lines, value, saving);
    }

    private static String validate(Metric m, List<Row> rows) {
        if (rows.isEmpty()) return "MISSING";
        if (rows.size() > 1) return "DUPLICATE";
        Row r = rows.getFirst();
        if (!m.unit.equals(r.unit)) return "UNIT";
        if (r.source.isBlank()) return "SOURCE";
        if (!r.value.matches("[0-9]+([.][0-9]+)?")) return "NUMBER";
        var value = new BigDecimal(r.value);
        if (m.unit.equals("PCT") && value.compareTo(BigDecimal.valueOf(100)) > 0) return "PERCENT";
        if (m.unit.equals("COUNT") && value.stripTrailingZeros().scale() > 0) return "FRACTION";
        return null;
    }
}
