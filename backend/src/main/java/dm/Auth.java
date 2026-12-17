package dm;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.util.*;

@Component
class Auth {
    record Principal(String tenant, String actor, String role) {}
    static final Set<String> ROLES = Set.of("analyst", "owner", "auditor");
    private final Map<String, Principal> tokens;

    Auth(@Value("${dm.tokens:}") String configured) {
        tokens = parse(configured);
    }

    static Map<String, Principal> parse(String configured) {
        var result = new HashMap<String, Principal>();
        for (String entry : configured.split(";")) {
            if (entry.isBlank()) continue;
            String[] parts = entry.split(":", -1);
            if (parts.length != 4 || parts[0].isBlank() || parts[1].isBlank()
                    || parts[2].isBlank() || !ROLES.contains(parts[3]))
                throw new IllegalArgumentException("Invalid dm.tokens entry");
            result.put(parts[0], new Principal(parts[1], parts[2], parts[3]));
        }
        return Map.copyOf(result);
    }

    Principal resolve(String header) {
        if (header == null || !header.startsWith("Bearer ")) return null;
        return tokens.get(header.substring(7));
    }
}
