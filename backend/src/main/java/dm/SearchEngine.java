package dm;

import java.util.*;

final class SearchEngine {
    private SearchEngine() {}

    static List<Map<String, Object>> rank(List<Map<String, Object>> documents, String query) {
        var terms = terms(query);
        if (terms.isEmpty()) return List.of();
        var result = new ArrayList<Map<String, Object>>();
        for (var document : documents) {
            var words = terms((String) document.get("text"));
            long matched = terms.stream().filter(words::contains).count();
            if (matched == 0) continue;
            double score = Math.round((double) matched / terms.size() * 100.0) / 100.0;
            var row = new LinkedHashMap<String, Object>();
            row.put("id", document.get("id"));
            row.put("version", document.get("version"));
            row.put("choice", document.get("choice"));
            row.put("score", score);
            result.add(row);
        }
        result.sort(Comparator.<Map<String, Object>, Double>comparing(row -> (Double) row.get("score"))
                .reversed().thenComparing(row -> (String) row.get("id")));
        return result.stream().limit(5).toList();
    }

    private static Set<String> terms(String text) {
        var result = new HashSet<String>();
        for (String word : text.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}]+")) {
            if (!word.isBlank()) result.add(canonical(word));
        }
        return result;
    }

    private static String canonical(String word) {
        if (word.startsWith("поддерж") || word.startsWith("сопровожд")) return "поддержка";
        if (word.startsWith("расход") || word.startsWith("стоимост") || word.startsWith("ставк")
                || word.startsWith("цен")) return "стоимость";
        if (word.startsWith("поставщ") || word.startsWith("подряд") || word.startsWith("провайдер"))
            return "поставщик";
        if (word.equals("sla") || word.startsWith("доступн")) return "доступность";
        if (word.startsWith("инцидент") || word.startsWith("сбо")) return "инциденты";
        return word;
    }
}
