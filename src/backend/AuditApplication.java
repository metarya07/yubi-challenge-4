package yubi.audit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@SpringBootApplication
public class AuditApplication {
    public static void main(String[] args) {
        if (!Runtime.version().version().equals(java.util.List.of(25, 0, 2))) {
            throw new IllegalStateException("Use JDK 25.0.2. Found " + Runtime.version());
        }
        SpringApplication.run(AuditApplication.class, args);
    }

    @Bean
    WebMvcConfigurer auditCors(@Value("${audit.allowed-origin}") String origin) {
        if (origin.contains("*")) throw new IllegalArgumentException("Use a single explicit frontend origin.");
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                registry.addMapping("/api/**")
                        .allowedOrigins(origin)
                        .allowedMethods("GET", "POST")
                        .allowedHeaders("Content-Type")
                        .maxAge(600);
            }
        };
    }
}
