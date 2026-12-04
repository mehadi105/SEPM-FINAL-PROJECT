package com.tenderhaat.config;

import com.tenderhaat.auth.JwtAuthenticationFilter;
import com.tenderhaat.auth.RestAccessDeniedHandler;
import com.tenderhaat.auth.RestAuthenticationEntryPoint;
import com.tenderhaat.auth.SecurityRoles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    private static final String CSP_DIRECTIVES =
        "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
            + "connect-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'self'";

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
        HttpSecurity http,
        JwtAuthenticationFilter jwtAuthenticationFilter,
        RestAuthenticationEntryPoint authenticationEntryPoint,
        RestAccessDeniedHandler accessDeniedHandler
    ) throws Exception {
        return http
            // Bearer JWT only; no cookie-based session state.
            .csrf(AbstractHttpConfigurer::disable)
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
                .requestMatchers(
                    HttpMethod.GET,
                    "/", "/index.html", "/app.js", "/styles.css", "/favicon.svg",
                    "/actuator/health", "/actuator/prometheus"
                ).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/tenders/mine").hasRole(SecurityRoles.BUYER)
                .requestMatchers(HttpMethod.GET, "/api/tenders", "/api/tenders/*").permitAll()
                .requestMatchers("/api/admin/**").hasRole(SecurityRoles.ADMIN)
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/tenders",
                    "/api/tenders/*/publish",
                    "/api/tenders/*/close",
                    "/api/tenders/*/cancel"
                ).hasRole(SecurityRoles.BUYER)
                .requestMatchers(HttpMethod.PUT, "/api/tenders/**").hasRole(SecurityRoles.BUYER)
                .requestMatchers(HttpMethod.DELETE, "/api/tenders/**").hasRole(SecurityRoles.BUYER)
                .requestMatchers(HttpMethod.GET, "/api/bids/mine").hasRole(SecurityRoles.SELLER)
                .requestMatchers(HttpMethod.GET, "/api/bids/tender/**").hasAnyRole(SecurityRoles.BUYER, SecurityRoles.ADMIN)
                .requestMatchers(HttpMethod.GET, "/api/bids/*").hasAnyRole(SecurityRoles.SELLER, SecurityRoles.BUYER, SecurityRoles.ADMIN)
                .requestMatchers(HttpMethod.POST, "/api/bids").hasRole(SecurityRoles.SELLER)
                .requestMatchers(HttpMethod.PUT, "/api/bids/**").hasRole(SecurityRoles.SELLER)
                .requestMatchers(HttpMethod.DELETE, "/api/bids/**").hasRole(SecurityRoles.SELLER)
                .requestMatchers(HttpMethod.POST, "/api/evaluations").hasRole(SecurityRoles.ADMIN)
                .requestMatchers(HttpMethod.PUT, "/api/evaluations/**").hasRole(SecurityRoles.ADMIN)
                .requestMatchers(HttpMethod.DELETE, "/api/evaluations/**").hasRole(SecurityRoles.ADMIN)
                .requestMatchers(HttpMethod.POST, "/api/approvals").hasRole(SecurityRoles.ADMIN)
                .requestMatchers(HttpMethod.GET, "/api/approvals/pending").hasRole(SecurityRoles.BUYER)
                .requestMatchers(HttpMethod.POST, "/api/approvals/*/approve", "/api/approvals/*/reject").hasRole(SecurityRoles.BUYER)
                .requestMatchers("/api/**").authenticated()
                .anyRequest().denyAll()
            )
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(authenticationEntryPoint)
                .accessDeniedHandler(accessDeniedHandler)
            )
            .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(CSP_DIRECTIVES)))
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
            .build();
    }
}
