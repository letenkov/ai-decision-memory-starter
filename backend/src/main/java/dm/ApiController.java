package dm;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
class ApiController {
    private final Commands.Store store;
    private final AiService ai;

    ApiController(Commands.Store store, AiService ai) {
        this.store = store;
        this.ai = ai;
    }

    private Auth.Principal principal(HttpServletRequest request, String... roles) {
        var principal = (Auth.Principal) request.getAttribute("dm.principal");
        if (roles.length > 0 && !List.of(roles).contains(principal.role()))
            throw new ApiException(403, "FORBIDDEN", "Role not allowed");
        return principal;
    }

    private Api api(HttpServletRequest request, String... roles) {
        return new Api(store, principal(request, roles));
    }

    @PostMapping(value = "/evidence", produces = "application/json")
    String evidence(HttpServletRequest request, @RequestBody JsonNode body,
                    @RequestHeader("Idempotency-Key") String key) {
        return api(request, "analyst").evidence(body, key);
    }

    @PostMapping(value = "/decisions", produces = "application/json")
    String submit(HttpServletRequest request, @RequestBody JsonNode body,
                  @RequestHeader("Idempotency-Key") String key) {
        return api(request, "analyst").submit(body, key);
    }

    @GetMapping(value = "/decisions/{id}", produces = "application/json")
    String get(HttpServletRequest request, @PathVariable String id) {
        return api(request).get(id);
    }

    @GetMapping(value = "/decisions", produces = "application/json")
    String registry(HttpServletRequest request, @RequestParam(required = false) String owner,
                    @RequestParam(required = false) String dueBefore) {
        return api(request).registry(owner, dueBefore);
    }

    @GetMapping(value = "/calendar", produces = "application/json")
    String calendar(HttpServletRequest request, @RequestParam(required = false) String on) {
        return api(request).calendar(on);
    }

    @GetMapping(value = "/decisions/{id}/audit", produces = "application/json")
    String audit(HttpServletRequest request, @PathVariable String id) {
        return api(request).audit(id);
    }

    @GetMapping(value = "/lessons/search", produces = "application/json")
    String search(HttpServletRequest request, @RequestParam String q) {
        return api(request).search(q);
    }

    @PostMapping(value = "/decisions/{id}/approval", produces = "application/json")
    String approve(HttpServletRequest request, @PathVariable String id, @RequestBody JsonNode body,
                   @RequestHeader("Idempotency-Key") String key) {
        return api(request, "owner").approve(id, body, key);
    }

    @PostMapping(value = "/decisions/{id}/reviews", produces = "application/json")
    String review(HttpServletRequest request, @PathVariable String id, @RequestBody JsonNode body,
                  @RequestHeader("Idempotency-Key") String key) {
        return api(request, "analyst").review(id, body, key);
    }

    @PostMapping(value = "/decisions/{id}/lessons", produces = "application/json")
    String lesson(HttpServletRequest request, @PathVariable String id, @RequestBody JsonNode body,
                  @RequestHeader("Idempotency-Key") String key) {
        return api(request, "owner").lesson(id, body, key);
    }

    @PostMapping(value = "/evidence/extraction", produces = "application/json")
    String extraction(HttpServletRequest request, @RequestBody JsonNode body,
                      @RequestHeader("Idempotency-Key") String key) {
        return ai.extract(principal(request, "analyst"), body, key);
    }

    @PostMapping(value = "/decisions/{id}/retrospective", produces = "application/json")
    String retrospective(HttpServletRequest request, @PathVariable String id, @RequestBody JsonNode body,
                         @RequestHeader("Idempotency-Key") String key) {
        return ai.retrospective(principal(request, "analyst", "owner"), id, body, key);
    }

    @GetMapping(value = "/search/decisions", produces = "application/json")
    String similar(HttpServletRequest request, @RequestParam String q,
                   @RequestParam(defaultValue = "semantic") String mode) {
        return ai.similar(principal(request), q, mode);
    }
}
