package com.example.retail_loan_document_completeness_checker.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

@Configuration(proxyBeanMethods = false)
@Profile("dev | (!test & !prod)")
public class DevCorsConfig implements WebMvcConfigurer {

    @Value("${app.cors.allowed-origins:http://localhost:5173,http://localhost:3000}")
    private String allowedOrigins;

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);

        registry.addMapping("/api/v1/dossiers/*/files/*/review")
                .allowedOrigins(origins)
                .allowedMethods("PATCH")
                .allowedHeaders("Authorization", "Content-Type", "X-XSRF-TOKEN", "X-Lender-Id")
                .maxAge(3600);
        registry.addMapping("/api/v1/dossiers/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "PATCH")
                .allowedHeaders("Authorization", "Content-Type", "X-XSRF-TOKEN", "X-Lender-Id")
                .exposedHeaders("Content-Disposition")
                .maxAge(3600);
        registry.addMapping("/api/v1/auth/register")
                .allowedOrigins(origins)
                .allowedMethods("POST")
                .allowedHeaders("Authorization", "Content-Type", "X-XSRF-TOKEN", "X-Lender-Id")
                .maxAge(3600);
    }
}