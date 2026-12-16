package com.example.retail_loan_document_completeness_checker.security;

import com.example.retail_loan_document_completeness_checker.repositories.AppUserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.io.IOException;
import java.util.Arrays;

@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
public class ConfirmSecurityConfig {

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
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) -> sendProblem(response,
                                HttpStatus.UNAUTHORIZED, "Confirmation authentication required",
                                "CONFIRM_AUTHENTICATION_REQUIRED"))
                        .accessDeniedHandler((request, response, exception) -> sendProblem(response,
                                HttpStatus.FORBIDDEN, "Confirmation access denied",
                                "CONFIRM_ACCESS_DENIED")))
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
        AppUserRepository userRepository = userRepositoryProvider.getIfAvailable();
        if (userRepository != null) {
            return new DatabaseUserDetailsService(userRepository);
        }
        return new InMemoryUserDetailsManager(
                User.withUsername("reviewer")
                        .password("{noop}reviewer123")
                        .authorities("ROLE_REVIEWER", "ROLE_OFFICER", "LENDER_DEFAULT")
                        .build(),
                User.withUsername("officer")
                        .password("{noop}officer123")
                        .authorities("ROLE_OFFICER", "LENDER_DEFAULT")
                        .build(),
                User.withUsername("checker")
                        .password("{noop}checker123")
                        .authorities("ROLE_CHECKER", "ROLE_OFFICER", "LENDER_DEFAULT")
                        .build(),
                User.withUsername("reviewer_vcb")
                        .password("{noop}reviewer123")
                        .authorities("ROLE_REVIEWER", "ROLE_OFFICER", "LENDER_VCB")
                        .build(),
                User.withUsername("reviewer_bidv")
                        .password("{noop}reviewer123")
                        .authorities("ROLE_REVIEWER", "ROLE_OFFICER", "LENDER_BIDV")
                        .build(),
                User.withUsername("customer")
                        .password("{noop}customer123")
                        .authorities("ROLE_CUSTOMER", "LENDER_DEFAULT")
                        .build(),
                User.withUsername("079099001234")
                        .password("{noop}customer123")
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
        response.setStatus(status.value());
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/problem+json");
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + title
                + "\",\"status\":" + status.value() + ",\"detail\":\"" + title
                + "\",\"code\":\"" + code + "\"}");
    }
}