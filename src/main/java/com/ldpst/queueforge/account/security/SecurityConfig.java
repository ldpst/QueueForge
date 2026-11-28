package com.ldpst.queueforge.account.security;

import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.ldpst.queueforge.account.service.AccountService;

@Configuration
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    UrlBasedCorsConfigurationSource corsConfigurationSource(
            @Value("${CORS_ALLOWED_ORIGINS:}") String allowedOrigins) {
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim).filter(value -> !value.isEmpty()).toList();
        if (origins.contains("*")) throw new IllegalArgumentException("CORS wildcard origin is not allowed");
        var cors = new CorsConfiguration();
        cors.setAllowedOrigins(origins);
        cors.setAllowCredentials(true);
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        cors.setAllowedHeaders(List.of("Content-Type", "X-CSRF-TOKEN", "Idempotency-Key"));
        cors.setMaxAge(3600L);
        var source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SecurityContextRepository contexts,
                                            AccountService accounts,
                                            UrlBasedCorsConfigurationSource corsSource) throws Exception {
        http.securityContext(context -> context.securityContextRepository(contexts))
                .cors(cors -> cors.configurationSource(corsSource))
                .csrf(csrf -> csrf.csrfTokenRepository(new HttpSessionCsrfTokenRepository())
                        .ignoringRequestMatchers("/api/v1/integrations/telegram/webhook"))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/favicon.svg",
                                "/login", "/register", "/password/forgot", "/password/reset",
                                "/email/confirm", "/organizations/**", "/app/**", "/admin/**",
                                "/operator/**", "/system/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/v3/api-docs",
                                "/v3/api-docs.yaml", "/api/v1/organizations",
                                "/api/v1/organizations/*",
                                "/api/v1/organizations/*/branches",
                                "/api/v1/organizations/*/branches/*",
                                "/api/v1/organizations/*/branches/*/services",
                                "/api/v1/organizations/*/branches/*/services/*",
                                "/api/v1/organizations/*/branches/*/services/*/queue",
                                "/api/v1/organizations/*/branches/*/board",
                                "/api/v1/auth/csrf").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login",
                                "/api/v1/auth/email/confirm", "/api/v1/auth/password/forgot",
                                "/api/v1/auth/password/reset",
                                "/api/v1/integrations/telegram/webhook").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/me", "/api/v1/auth/profile").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/system/users",
                                "/api/v1/system/organizations", "/api/v1/system/audit",
                                "/api/v1/system/metrics",
                                "/api/v1/admin/organizations/*/audit").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/system/users/*/status",
                                "/api/v1/system/organizations/*/status").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/auth/profile").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/notifications/preferences",
                                "/api/v1/notifications/telegram").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/notifications/preferences/*").authenticated()
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/notifications/preferences/*",
                                "/api/v1/notifications/telegram").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/notifications/telegram/link").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/operator/windows",
                                "/api/v1/tickets", "/api/v1/tickets/*",
                                "/api/v1/analytics/me",
                                "/api/v1/admin/organizations/*/analytics").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/tickets", "/api/v1/tickets/*/cancel")
                        .authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/operator/windows/*/status").authenticated()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/operator/windows/*/call",
                                "/api/v1/operator/windows/*/tickets/*/start",
                                "/api/v1/operator/windows/*/tickets/*/complete",
                                "/api/v1/operator/windows/*/tickets/*/skip").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/email/confirmation/request").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/admin/organizations").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/admin/organizations",
                                "/api/v1/admin/organizations/*").authenticated()
                        .requestMatchers(HttpMethod.PUT, "/api/v1/admin/organizations/*").authenticated()
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/admin/organizations/*/branches",
                                "/api/v1/admin/organizations/*/branches/*",
                                "/api/v1/admin/organizations/*/branches/*/services",
                                "/api/v1/admin/organizations/*/branches/*/services/*",
                                "/api/v1/admin/organizations/*/branches/*/windows",
                                "/api/v1/admin/organizations/*/branches/*/windows/*",
                                "/api/v1/admin/organizations/*/branches/*/windows/*/services").authenticated()
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/admin/organizations/*/branches",
                                "/api/v1/admin/organizations/*/branches/*/services",
                                "/api/v1/admin/organizations/*/branches/*/windows").authenticated()
                        .requestMatchers(HttpMethod.PUT,
                                "/api/v1/admin/organizations/*/branches/*",
                                "/api/v1/admin/organizations/*/branches/*/status",
                                "/api/v1/admin/organizations/*/branches/*/services/*",
                                "/api/v1/admin/organizations/*/branches/*/services/*/active",
                                "/api/v1/admin/organizations/*/branches/*/windows/*/status",
                                "/api/v1/admin/organizations/*/branches/*/windows/*/services").authenticated()
                        .requestMatchers(HttpMethod.POST, "/api/v1/staff/invitations/accept",
                                "/api/v1/admin/organizations/*/operators",
                                "/api/v1/admin/organizations/*/invitations",
                                "/api/v1/admin/organizations/*/invitations/*/resend",
                                "/api/v1/admin/organizations/*/invitations/*/revoke",
                                "/api/v1/admin/organizations/*/memberships/*/revoke",
                                "/api/v1/admin/organizations/*/branches/*/windows/*/operator").authenticated()
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/admin/organizations/*/invitations",
                                "/api/v1/admin/organizations/*/memberships",
                                "/api/v1/admin/organizations/*/branches/*/windows/*/operator").authenticated()
                        .requestMatchers(HttpMethod.DELETE,
                                "/api/v1/admin/organizations/*/branches/*/windows/*/operator").authenticated()
                        .anyRequest().denyAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .logout(logout -> logout.logoutUrl("/api/v1/auth/logout")
                        .logoutSuccessHandler((request, response, authentication) -> response.setStatus(204))
                        .invalidateHttpSession(true).clearAuthentication(true))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable);
        http.addFilterBefore(new AccountSessionFilter(accounts), AuthorizationFilter.class);
        return http.build();
    }
}
