package dm;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class AiConfig {
    @Bean
    AiGateway aiGateway(@Value("${dm.ai.provider:manual}") String provider,
                        @Value("${dm.ai.model:gpt-4o-mini}") String model,
                        @Value("${dm.ai.api-key:}") String apiKey) {
        return switch (provider) {
            case "manual" -> new ManualAiGateway();
            case "local" -> new LocalAiGateway();
            case "openai" -> new SpringAiGateway(apiKey, model);
            default -> throw new IllegalStateException("Unknown DM_AI_PROVIDER: " + provider);
        };
    }
}
