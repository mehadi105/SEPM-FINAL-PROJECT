package com.tenderhaat.auth;

import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.DecodedJWT;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    public static final String AUTH_ERROR_ATTRIBUTE = "tenderhaat.auth.error";

    private final JwtService jwtService;
    private final AuthAccountGateway accountGateway;

    public JwtAuthenticationFilter(JwtService jwtService) {
        this(jwtService, (AuthAccountGateway) null);
    }

    @Autowired
    public JwtAuthenticationFilter(JwtService jwtService, ObjectProvider<AuthAccountGateway> accountGatewayProvider) {
        this(jwtService, accountGatewayProvider == null ? null : accountGatewayProvider.getIfAvailable());
    }

    JwtAuthenticationFilter(JwtService jwtService, AuthAccountGateway accountGateway) {
        this.jwtService = jwtService;
        this.accountGateway = accountGateway;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith("Bearer ")
            && SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = authorization.substring(7).trim();
            try {
                DecodedJWT jwt = jwtService.verify(token);
                String email = jwtService.extractEmail(jwt);
                String role = jwtService.extractRole(jwt);

                if (accountGateway != null && !accountGateway.isAccountActive(email)) {
                    SecurityContextHolder.clearContext();
                    request.setAttribute(AUTH_ERROR_ATTRIBUTE, "Account is disabled or unavailable");
                    chain.doFilter(request, response);
                    return;
                }

                var authentication = new UsernamePasswordAuthenticationToken(
                    email,
                    null,
                    List.of(new SimpleGrantedAuthority(SecurityRoles.ROLE_PREFIX + role))
                );
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authentication);
            } catch (JWTVerificationException ex) {
                SecurityContextHolder.clearContext();
                request.setAttribute(AUTH_ERROR_ATTRIBUTE, "Invalid, expired, or revoked bearer token");
            }
        }
        chain.doFilter(request, response);
    }
}
