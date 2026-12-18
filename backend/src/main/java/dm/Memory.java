package dm;

import org.flywaydb.core.Flyway;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import java.nio.file.Path;

@SpringBootApplication
public class Memory {
    public static void main(String[] args) {
        try {
            if (args.length == 1 && args[0].equals("migrate")) {
                var url = "jdbc:postgresql://127.0.0.1:" + System.getenv().getOrDefault("DM_PORT","55432") + "/memory";
                var result = Flyway.configure().dataSource(url, "dm_migrator", System.getenv("DM_MIGRATOR_PASSWORD"))
                        .load().migrate();
                System.out.println("migrations=" + result.migrationsExecuted);
                return;
            }
            if (args.length == 1 && args[0].equals("api")) {
                SpringApplication.run(Memory.class);
                return;
            }
            if ((args.length == 1 || args.length == 2) && args[0].equals("eval-ai")) {
                String provider = args.length == 2 ? args[1] : "local";
                var env = System.getenv();
                String defaultModel = provider.equals("ollama") ? "qwen3.8:27b" : "gpt-4o-mini";
                var gateway = AiConfig.gateway(provider, env.getOrDefault("DM_AI_BASE_URL", ""),
                        env.getOrDefault("DM_AI_API_KEY", ""), env.getOrDefault("DM_AI_MODEL", defaultModel));
                System.out.println(AiEvaluation.run(Path.of("../fixtures"), gateway));
                return;
            }
            var files = new DemoFiles(Path.of("../fixtures"));
            try (var context = new SpringApplicationBuilder(Memory.class).web(WebApplicationType.NONE).run()) {
                var store = context.getBean(Commands.Store.class);
                var analyst = new Commands(store, "demo", "analyst");
                var owner = new Commands(store, "demo", "Руководитель закупок");
                String response;
                if (args.length == 2 && args[0].equals("import-demo"))
                    response = analyst.importDemo(files.draft(), args[1]);
                else if (args.length == 4 && args[0].equals("approve"))
                    response = owner.approve(args[1], Integer.parseInt(args[2]), args[3]);
                else if (args.length == 3 && args[0].equals("review-demo"))
                    response = analyst.review(files.batch(args[1]), args[2]);
                else throw new IllegalArgumentException("Invalid command");
                System.out.println(response);
            }
        } catch (Exception e) {
            System.err.println("Command failed: " + e.getClass().getSimpleName());
            System.exit(1);
        }
    }
}
