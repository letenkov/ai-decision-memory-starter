package dm;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
class ApiController {
    private final Commands.Store store;

    ApiController(Commands.Store store) {
        this.store = store;
    }

    private Api api(HttpServletRequest request, String... roles) {
        var principal = (Auth.Principal) request.getAttribute("dm.principal");
        if (roles.length > 0 && !List.of(roles).contains(principal.role()))
            throw new ApiException(403, "FORBIDDEN", "Role not allowed");
        return new Api(store, principal);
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
}
