package dm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.*;

final class LocalAiGateway implements AiGateway {
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Map<String, Integer> MONTHS = months();

    public String provider() {
        return "local";
    }

    public Result extract(String id, int version, String text) {
        var claims = DemoFiles.JSON.createArrayNode();
        for (String field : List.of("choice", "reason", "alternative.option", "alternative.rejection",
                "approvedOn", "period", "reviewOn", "owner", "cost.baseline", "cost.target",
                "sla.target", "incidents.target")) {
            claim(claims, field, null, id, null);
        }

        Matcher selected = find("Решили\\s+[^.!?]+\\.", text);
        if (selected != null) {
            String value = selected.group().replaceFirst("(?i)^Решили\\s+", "")
                    .replaceFirst("(?i)^с февраля\\s+", "").replaceFirst("\\.$", "");
            set(claims, "choice", capitalize(value), id, selected.group());
        }
        Matcher reason = find("Причина\\s+—\\s+[^.!?]+\\.", text);
        if (reason != null) {
            String value = reason.group().replaceFirst("(?i)^Причина\\s+—\\s+", "")
                    .replaceFirst("\\.$", "");
            set(claims, "reason", capitalize(value), id, reason.group());
        }
        Matcher rejected = find("([^.!?\\n]+)\\s+отклонили\\s+из-за\\s+([^.!?]+)\\.", text);
        if (rejected != null) {
            set(claims, "alternative.option", rejected.group(1).trim(), id, rejected.group());
            set(claims, "alternative.rejection", rejected.group(2).trim(), id, rejected.group());
        }
        Matcher approved = find("(?m)^#.*от\\s+([0-9]{2})\\.([0-9]{2})\\.([0-9]{4}).*$", text);
        if (approved != null) {
            String value = approved.group(3) + "-" + approved.group(2) + "-" + approved.group(1);
            set(claims, "approvedOn", value, id, approved.group());
        }
        Matcher period = find("За\\s+([А-Яа-я]+)\\s+([0-9]{4})\\s+года[^.!?]+\\.", text);
        if (period != null && MONTHS.containsKey(period.group(1).toLowerCase(Locale.ROOT))) {
            String value = "%s-%02d".formatted(period.group(2), MONTHS.get(period.group(1).toLowerCase(Locale.ROOT)));
            set(claims, "period", value, id, period.group());
            Matcher sla = Pattern.compile("не ниже\\s+([0-9]+(?:,[0-9]+)?)%", FLAGS).matcher(period.group());
            if (sla.find()) set(claims, "sla.target", sla.group(1).replace(',', '.'), id, period.group());
            Matcher incidents = Pattern.compile("максимум\\s+([0-9]+)\\s+инцидентов", FLAGS).matcher(period.group());
            if (incidents.find()) set(claims, "incidents.target", incidents.group(1), id, period.group());
        }
        Matcher review = find("Проверку\\s+([0-9]{1,2})\\s+([А-Яа-я]+)\\s+проведёт\\s+([^.!?]+)\\.", text);
        if (review != null && MONTHS.containsKey(review.group(2).toLowerCase(Locale.ROOT))) {
            int year = approved != null ? Integer.parseInt(approved.group(3)) : 1970;
            if (period != null) year = Integer.parseInt(period.group(2));
            if (year != 1970) {
                String value = LocalDate.of(year, MONTHS.get(review.group(2).toLowerCase(Locale.ROOT)),
                        Integer.parseInt(review.group(1))).toString();
                set(claims, "reviewOn", value, id, review.group());
            }
            set(claims, "owner", capitalize(review.group(3).trim()), id, review.group());
        }
        Matcher baseline = find("Текущая стоимость\\s+([0-9 ]+)\\s*₽[^.!?]*\\.", text);
        if (baseline != null) {
            set(claims, "cost.baseline", baseline.group(1).replace(" ", ""), id, baseline.group());
        }
        Matcher target = find("Предполагаем[^.!?]*обойдётся\\s+максимум[^.!?]*\\.", text);
        if (target != null) {
            Matcher amount = Pattern.compile("максимум\\s+(?:в\\s+)?([0-9 ]+)\\s*₽", FLAGS).matcher(target.group());
            if (amount.find()) set(claims, "cost.target", amount.group(1).replace(" ", ""), id, target.group());
        }
        var data = DemoFiles.JSON.createObjectNode();
        data.set("claims", claims);
        return new Result(data, "local-extract-v1", 0, 0);
    }

    public Result retrospective(JsonNode review) {
        var data = DemoFiles.JSON.createObjectNode();
        var observations = data.putArray("observations");
        data.putArray("explanations");
        var questions = data.putArray("questions");
        for (JsonNode result : review.get("results")) {
            String code = result.get("code").asText();
            String status = result.get("status").asText();
            String source = "review:" + review.get("reviewId").asText();
            String unit = "";
            for (JsonNode input : review.get("observations")) {
                if (code.equals(input.get("code").asText())) {
                    source = input.get("source").asText();
                    unit = input.get("unit").asText();
                    break;
                }
            }
            StringBuilder fact = new StringBuilder(code).append(": ").append(status);
            if (!result.get("actual").isNull()) {
                fact.append("; факт ").append(result.get("actual").asText());
                if (!unit.isBlank()) fact.append(' ').append(unit);
            }
            if (!result.get("savingPercent").isNull()) {
                fact.append("; экономия ").append(result.get("savingPercent").asText()).append('%');
            }
            observations.addObject().put("fact", fact.toString()).put("source", source);
            if (status.equals("MISSED")) questions.add("Почему метрика " + code + " отклонилась от цели?");
            if (status.equals("UNKNOWN")) questions.add("Какой источник позволит проверить метрику " + code + "?");
        }
        return new Result(data, "local-retrospective-v1", 0, 0);
    }

    private static Matcher find(String regex, String text) {
        Matcher matcher = Pattern.compile(regex, FLAGS).matcher(text);
        return matcher.find() ? matcher : null;
    }

    private static void claim(ArrayNode claims, String field, String value, String source, String quote) {
        var claim = claims.addObject().put("field", field);
        claim.put("value", value).put("sourceId", source).put("quote", quote);
    }

    private static void set(ArrayNode claims, String field, String value, String source, String quote) {
        for (JsonNode claim : claims) {
            if (claim.get("field").asText().equals(field)) {
                ((ObjectNode) claim).put("value", value).put("quote", quote);
                return;
            }
        }
        claim(claims, field, value, source, quote);
    }

    private static String capitalize(String value) {
        if (value.isEmpty()) return value;
        return value.substring(0, 1).toUpperCase(Locale.ROOT) + value.substring(1);
    }

    private static Map<String, Integer> months() {
        var result = new HashMap<String, Integer>();
        String[] names = {"январь", "февраль", "март", "апрель", "май", "июнь",
                "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь"};
        String[] genitive = {"января", "февраля", "марта", "апреля", "мая", "июня",
                "июля", "августа", "сентября", "октября", "ноября", "декабря"};
        for (int i = 0; i < names.length; i++) {
            result.put(names[i], i + 1);
            result.put(genitive[i], i + 1);
        }
        return Map.copyOf(result);
    }
}
