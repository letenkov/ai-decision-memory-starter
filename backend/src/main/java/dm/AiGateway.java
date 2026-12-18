package dm;

import com.fasterxml.jackson.databind.JsonNode;

interface AiGateway {
    String provider();

    Result extract(String evidenceId, int version, String text);

    Result retrospective(JsonNode review);

    record Result(JsonNode data, String model, int inputTokens, int outputTokens) {}
}

final class ManualAiGateway implements AiGateway {
    public String provider() {
        return "manual";
    }

    public Result extract(String evidenceId, int version, String text) {
        throw new ApiException(503, "AI_DISABLED", "Manual mode: use the draft form");
    }

    public Result retrospective(JsonNode review) {
        throw new ApiException(503, "AI_DISABLED", "Manual mode: record the lesson manually");
    }
}
