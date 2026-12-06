package com.tenderhaat.unit;

import com.tenderhaat.auth.AuthService;
import com.tenderhaat.auth.JwtAuthenticationFilter;
import com.tenderhaat.auth.JwtService;
import com.tenderhaat.auth.RestAccessDeniedHandler;
import com.tenderhaat.auth.RestAuthenticationEntryPoint;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.GlobalExceptionHandler;
import com.tenderhaat.config.SecurityConfig;
import com.tenderhaat.config.TimeConfig;
import com.tenderhaat.controller.AuthController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
    AuthController.class,
    SecurityConfigAndAuthControllerTest.RoleContractProbeController.class
})
@Import({
    SecurityConfig.class,
    TimeConfig.class,
    JwtService.class,
    JwtAuthenticationFilter.class,
    RestAuthenticationEntryPoint.class,
    RestAccessDeniedHandler.class,
    AuthService.class,
    GlobalExceptionHandler.class,
    SecurityConfigAndAuthControllerTest.RoleContractProbeController.class
})
@TestPropertySource(properties = {
    "app.jwt.secret=test-only-hmac-secret-minimum-32-characters-2026",
    "app.jwt.expiry-minutes=60"
})
class SecurityConfigAndAuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @RestController
    static class RoleContractProbeController {
        @GetMapping("/api/admin/ping")
        @PreAuthorize("hasRole('ADMIN')")
        public Map<String, String> adminPing() {
            return Map.of("role", SecurityRoles.ADMIN);
        }

        @GetMapping("/api/tenders/mine")
        @PreAuthorize("hasRole('BUYER')")
        public Map<String, String> buyerTenders() {
            return Map.of("role", SecurityRoles.BUYER);
        }

        @GetMapping("/api/bids/mine")
        @PreAuthorize("hasRole('SELLER')")
        public Map<String, String> sellerBids() {
            return Map.of("role", SecurityRoles.SELLER);
        }
    }

    @Test
    void anonymousRequestsToProtectedRoutesReturnJson401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401))
            .andExpect(jsonPath("$.error").value("Unauthorized"))
            .andExpect(jsonPath("$.message").value("Authentication required"))
            .andExpect(jsonPath("$.path").value("/api/auth/me"));
    }

    @Test
    void invalidBearerTokenReturnsJson401WithSanitizedMessage() throws Exception {
        mockMvc.perform(get("/api/auth/me")
                .header("Authorization", "Bearer invalid.jwt.token"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.status").value(401))
            .andExpect(jsonPath("$.message").value("Invalid, expired, or revoked bearer token"))
            .andExpect(jsonPath("$.path").value("/api/auth/me"));
    }

    @Test
    void validJwtAuthenticatesMeEndpointAndIncludesCspHeader() throws Exception {
        String buyerToken = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);

        mockMvc.perform(get("/api/auth/me")
                .header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk())
            .andExpect(header().exists("Content-Security-Policy"))
            .andExpect(jsonPath("$.email").value("buyer@example.test"))
            .andExpect(jsonPath("$.role").value("BUYER"))
            .andExpect(jsonPath("$.authorities[0]").value("ROLE_BUYER"))
            .andExpect(jsonPath("$.authenticated").value(true));
    }

    @Test
    void publicAdminRegistrationIsForbidden() throws Exception {
        String body = """
            {
              "fullName": "Rogue Admin",
              "email": "admin@example.test",
              "password": "StrongPassword#2026",
              "role": "ADMIN"
            }
            """;

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403))
            .andExpect(jsonPath("$.message").value("Administrator self-registration is disabled"));
    }

    @Test
    void invalidRegisterPayloadReturns400ValidationError() throws Exception {
        String shortPasswordBody = """
            {
              "fullName": "Buyer One",
              "email": "buyer@example.test",
              "password": "short",
              "role": "BUYER"
            }
            """;

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(shortPasswordBody))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));

        String missingBuyerOrgBody = """
            {
              "fullName": "Buyer One",
              "email": "buyer@example.test",
              "password": "StrongPassword#2026",
              "role": "BUYER",
              "companyName": ""
            }
            """;

        mockMvc.perform(post("/api/auth/register")
                .contentType(MediaType.APPLICATION_JSON)
                .content(missingBuyerOrgBody))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void enforcesRoleBasedAccessAcrossAdminBuyerAndSeller() throws Exception {
        String adminToken = jwtService.issue("admin@example.test", SecurityRoles.ADMIN);
        String buyerToken = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);
        String sellerToken = jwtService.issue("seller@example.test", SecurityRoles.SELLER);

        mockMvc.perform(get("/api/admin/ping").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value("ADMIN"));
        mockMvc.perform(get("/api/admin/ping").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403))
            .andExpect(jsonPath("$.message").value("Insufficient permissions"));

        mockMvc.perform(get("/api/tenders/mine").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value("BUYER"));
        mockMvc.perform(get("/api/tenders/mine").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/bids/mine").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.role").value("SELLER"));
        mockMvc.perform(get("/api/bids/mine").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isForbidden());
    }

    @Test
    void logoutRequiresAuthenticationAndReportsPendingPersistenceWithoutFakeDb() throws Exception {
        mockMvc.perform(post("/api/auth/logout"))
            .andExpect(status().isUnauthorized());

        String sellerToken = jwtService.issue("seller@example.test", SecurityRoles.SELLER);
        mockMvc.perform(post("/api/auth/logout")
                .header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.status").value(503));
    }
}
