package dm;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AiConfig {
    @Bean
    AiGateway aiGateway(@Value("${dm.ai.provider:manual}") String provider,
                        @Value("${dm.ai.model:gpt-4o-mini}") String model,
                        @Value("${dm.ai.api-key:}") String apiKey,
                        @Value("${dm.ai.base-url:}") String baseUrl) {
        return gateway(provider, baseUrl, apiKey, model);
    }

    static AiGateway gateway(String provider, String baseUrl, String apiKey, String model) {
        return switch (provider) {
            case "manual" -> new ManualAiGateway();
            case "local" -> new LocalAiGateway();
            case "openai" -> new SpringAiGateway("openai", baseUrl, apiKey, model);
            case "ollama" -> {
                String url = (baseUrl.isBlank() ? "http://127.0.0.1:11434" : baseUrl).replaceAll("/+$", "");
                yield new SpringAiGateway("ollama", url.endsWith("/v1") ? url : url + "/v1", "ollama", model);
            }
            default -> throw new IllegalStateException("Unknown DM_AI_PROVIDER: " + provider);
        };
    }
}
