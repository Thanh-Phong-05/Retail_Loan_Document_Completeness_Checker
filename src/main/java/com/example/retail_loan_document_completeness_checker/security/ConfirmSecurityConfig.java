package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.repositories.AppUserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.util.Arrays;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class ConfirmSecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(ConfirmSecurityConfig.class);

    private static final RequestMatcher CONFIRM_ROUTES = request ->
            (HttpMethod.POST.matches(request.getMethod())
                    && requestPath(request).matches("/api/v1/dossiers/[^/]+/confirm"))
                    || (HttpMethod.GET.matches(request.getMethod())
                    && requestPath(request).matches("/api/v1/dossiers/[^/]+/confirm-operations/[^/]+"));

    @Bean
    SecurityFilterChain confirmSecurityFilterChain(HttpSecurity http, Environment environment) throws Exception {
        boolean testProfile = isTestProfile(environment);
        boolean prodProfile = isProdProfile(environment);

        http.securityMatcher("/api/v1/**")
                .cors(Customizer.withDefaults())
                .authorizeHttpRequests(requests -> {
                    if (testProfile) {
                        requests.anyRequest().permitAll();
                    } else {
                        requests.requestMatchers(HttpMethod.OPTIONS, "/api/v1/**").permitAll()
                                .requestMatchers(HttpMethod.POST, "/api/v1/auth/register").permitAll()
                                .anyRequest().authenticated();
                    }
                })
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) -> {
                            boolean confirmRoute = CONFIRM_ROUTES.matches(request);
                            sendProblem(
                                    response,
                                    HttpStatus.UNAUTHORIZED,
                                    confirmRoute ? "Confirmation authentication required" : "Authentication required",
                                    confirmRoute ? "CONFIRM_AUTHENTICATION_REQUIRED" : "AUTHENTICATION_REQUIRED"
                            );
                        })
                        .accessDeniedHandler((request, response, exception) -> {
                            boolean confirmRoute = CONFIRM_ROUTES.matches(request);
                            sendProblem(
                                    response,
                                    HttpStatus.FORBIDDEN,
                                    confirmRoute ? "Confirmation access denied" : "Access denied",
                                    confirmRoute ? "CONFIRM_ACCESS_DENIED" : "ACCESS_DENIED"
                            );
                        }))
                .formLogin(login -> login.disable());

        if (testProfile || prodProfile) {
            http.csrf(csrf -> csrf.requireCsrfProtectionMatcher(request ->
                    HttpMethod.POST.matches(request.getMethod()) && CONFIRM_ROUTES.matches(request)));
        } else {
            http.csrf(csrf -> csrf.disable());
        }

        if (testProfile) {
            http.httpBasic(basic -> basic.disable());
        } else {
            http.httpBasic(basic -> basic.authenticationEntryPoint((request, response, exception) ->
                    sendProblem(response, HttpStatus.UNAUTHORIZED,
                            "Invalid authentication credentials",
                            "AUTHENTICATION_FAILED")));
        }

        return http.build();
    }

    @Bean
    UserDetailsService confirmUserDetailsService(
            Environment environment,
            ObjectProvider<AppUserRepository> userRepositoryProvider
    ) {
        if (isTestProfile(environment)) {
            return username -> {
                throw new UsernameNotFoundException("No production users are configured");
            };
        }
        boolean prodProfile = isProdProfile(environment);
        AppUserRepository userRepository = userRepositoryProvider.getIfAvailable();
        if (userRepository != null) {
            boolean seedDemoUsers = !prodProfile
                    && environment.getProperty("app.security.seed-demo-users", Boolean.class, true);
            return new DatabaseUserDetailsService(userRepository, seedDemoUsers);
        }
        if (prodProfile) {
            throw new IllegalStateException(
                    "AppUserRepository is required in prod profile; in-memory fallback users are forbidden");
        }

        log.warn("Using in-memory dev fallback users because AppUserRepository is unavailable (non-prod only)");
        PasswordEncoder encoder = PasswordEncoderFactories.createDelegatingPasswordEncoder();
        return new InMemoryUserDetailsManager(
                User.withUsername("reviewer")
                        .password(encoder.encode("reviewer123"))
                        .authorities("ROLE_REVIEWER", "LENDER_DEFAULT")
                        .build(),
                User.withUsername("officer")
                        .password(encoder.encode("officer123"))
                        .authorities("ROLE_OFFICER", "LENDER_DEFAULT")
                        .build(),
                User.withUsername("checker")
                        .password(encoder.encode("checker123"))
                        .authorities("ROLE_CHECKER", "LENDER_DEFAULT")
                        .build(),
                User.withUsername("reviewer_vcb")
                        .password(encoder.encode("reviewer123"))
                        .authorities("ROLE_REVIEWER", "LENDER_VCB")
                        .build(),
                User.withUsername("checker_vcb")
                        .password(encoder.encode("checker123"))
                        .authorities("ROLE_CHECKER", "LENDER_VCB")
                        .build(),
                User.withUsername("officer_bidv")
                        .password(encoder.encode("officer123"))
                        .authorities("ROLE_OFFICER", "LENDER_BIDV")
                        .build(),
                User.withUsername("checker_bidv")
                        .password(encoder.encode("checker123"))
                        .authorities("ROLE_CHECKER", "LENDER_BIDV")
                        .build(),
                User.withUsername("customer")
                        .password(encoder.encode("customer123"))
                        .authorities("ROLE_CUSTOMER", "LENDER_DEFAULT")
                        .build()
        );
    }

    private static boolean isTestProfile(Environment environment) {
        return Arrays.asList(environment.getActiveProfiles()).contains("test");
    }

    private static boolean isProdProfile(Environment environment) {
        return Arrays.asList(environment.getActiveProfiles()).contains("prod");
    }

    private static String requestPath(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length());
    }

    private static void sendProblem(HttpServletResponse response, HttpStatus status,
                                    String title, String code) throws IOException {
        String safeTitle = jsonEscape(PiiMaskingUtil.maskText(title));
        String safeCode = jsonEscape(code);
        response.setStatus(status.value());
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/problem+json");
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + safeTitle
                + "\",\"status\":" + status.value() + ",\"detail\":\"" + safeTitle
                + "\",\"code\":\"" + safeCode + "\"}");
    }

    private static String jsonEscape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}