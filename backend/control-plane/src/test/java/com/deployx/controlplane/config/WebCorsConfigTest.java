package com.deployx.controlplane.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

class WebCorsConfigTest {

    @Test
    void parsesCommaSeparatedOriginsAndIgnoresBlanksAndDuplicates() {
        assertThat(WebCorsConfig.parseOrigins(" http://localhost:5173, , http://127.0.0.1:5173 , http://localhost:5173 "))
                .containsExactly("http://localhost:5173", "http://127.0.0.1:5173");
        assertThat(WebCorsConfig.parseOrigins("   ")).isEmpty();
        assertThat(WebCorsConfig.parseOrigins(null)).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void registersCorsMappingOnApiV1OnlyWithExplicitOrigins() throws Exception {
        WebCorsConfig config = new WebCorsConfig("http://localhost:5173,https://dash.example.com");
        CorsRegistry registry = new CorsRegistry();
        config.addCorsMappings(registry);

        Method method = CorsRegistry.class.getDeclaredMethod("getCorsConfigurations");
        method.setAccessible(true);
        Map<String, CorsConfiguration> mappings = (Map<String, CorsConfiguration>) method.invoke(registry);

        assertThat(mappings).containsOnlyKeys("/api/v1/**");
        CorsConfiguration apiCors = mappings.get("/api/v1/**");
        assertThat(apiCors.getAllowedOriginPatterns()).containsExactly("http://localhost:5173", "https://dash.example.com");
        assertThat(apiCors.getAllowedMethods()).contains("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
        assertThat(apiCors.getAllowCredentials()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void disablesAllowCredentialsWhenWildcardOriginConfigured() throws Exception {
        WebCorsConfig config = new WebCorsConfig("*");
        CorsRegistry registry = new CorsRegistry();
        config.addCorsMappings(registry);

        Method method = CorsRegistry.class.getDeclaredMethod("getCorsConfigurations");
        method.setAccessible(true);
        Map<String, CorsConfiguration> mappings = (Map<String, CorsConfiguration>) method.invoke(registry);

        CorsConfiguration apiCors = mappings.get("/api/v1/**");
        assertThat(apiCors.getAllowCredentials()).isFalse();
    }
}
