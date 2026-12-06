package com.tenderhaat.unit;

import com.tenderhaat.auth.JwtAuthenticationFilter;
import com.tenderhaat.auth.JwtService;
import com.tenderhaat.auth.RestAccessDeniedHandler;
import com.tenderhaat.auth.RestAuthenticationEntryPoint;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.GlobalExceptionHandler;
import com.tenderhaat.config.SecurityConfig;
import com.tenderhaat.config.TimeConfig;
import com.tenderhaat.controller.TenderController;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.dto.TenderDtos;
import com.tenderhaat.service.TenderService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = TenderController.class)
@Import({
    SecurityConfig.class,
    TimeConfig.class,
    JwtService.class,
    JwtAuthenticationFilter.class,
    RestAuthenticationEntryPoint.class,
    RestAccessDeniedHandler.class,
    GlobalExceptionHandler.class
})
@TestPropertySource(properties = {
    "app.jwt.secret=test-only-hmac-secret-minimum-32-characters-2026",
    "app.jwt.expiry-minutes=60"
})
class TenderControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private TenderService tenderService;

    @Test
    void publicBrowseAllowsAnonymousAndBuyerEndpointsRequireBuyerRole() throws Exception {
        when(tenderService.browsePublicTenders(any(), any(), any(), any(), eq(false)))
            .thenReturn(List.of());

        mockMvc.perform(get("/api/tenders"))
            .andExpect(status().isOk());

        mockMvc.perform(get("/api/tenders/mine"))
            .andExpect(status().isUnauthorized());

        String sellerToken = jwtService.issue("seller@example.test", SecurityRoles.SELLER);
        String adminToken = jwtService.issue("admin@example.test", SecurityRoles.ADMIN);
        String buyerToken = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);

        mockMvc.perform(get("/api/tenders/mine").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/tenders/mine").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/tenders/mine").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk());
    }

    @Test
    void closeCancelPublishEditDeleteRejectAnonymousAndNonBuyers() throws Exception {
        String sellerToken = jwtService.issue("seller@example.test", SecurityRoles.SELLER);
        String adminToken = jwtService.issue("admin@example.test", SecurityRoles.ADMIN);
        String buyerToken = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);

        String validBody = """
            {
              "tenderCode": "TH-2026-100",
              "title": "Campus Fiber Upgrade",
              "description": "Supply and lay single-mode optical fiber across campus blocks",
              "submissionDeadline": "2026-12-20T12:00:00Z",
              "estimatedBudget": 45000.00
            }
            """;

        mockMvc.perform(post("/api/tenders").contentType(MediaType.APPLICATION_JSON).content(validBody))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/tenders").header("Authorization", "Bearer " + sellerToken)
                .contentType(MediaType.APPLICATION_JSON).content(validBody))
            .andExpect(status().isForbidden());

        var detail = new TenderDtos.TenderDetailResponse(
            1L,
            "TH-2026-100",
            "Campus Fiber Upgrade",
            "Supply and lay single-mode optical fiber across campus blocks",
            10L,
            "KUET",
            100L,
            "Buyer",
            TenderStatus.DRAFT,
            Instant.parse("2026-12-20T12:00:00Z"),
            new BigDecimal("45000.00"),
            Instant.parse("2026-12-04T06:00:00Z"),
            false
        );
        when(tenderService.createDraft(any())).thenReturn(detail);
        when(tenderService.close(1L)).thenReturn(detail);
        when(tenderService.cancel(eq(1L), any())).thenReturn(detail);

        mockMvc.perform(post("/api/tenders").header("Authorization", "Bearer " + buyerToken)
                .contentType(MediaType.APPLICATION_JSON).content(validBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tenderCode").value("TH-2026-100"));

        mockMvc.perform(post("/api/tenders/1/close").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/tenders/1/close").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/tenders/1/close").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/tenders/1/cancel").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/tenders/1/cancel").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk());

        mockMvc.perform(put("/api/tenders/1").header("Authorization", "Bearer " + sellerToken)
                .contentType(MediaType.APPLICATION_JSON).content(validBody))
            .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/tenders/1").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden());
    }

    @Test
    void createDraftReturns400OnInvalidPayload() throws Exception {
        String buyerToken = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);
        String invalidBody = """
            {
              "title": "PC",
              "description": "short",
              "submissionDeadline": "2026-12-20T12:00:00Z",
              "estimatedBudget": -5
            }
            """;

        mockMvc.perform(post("/api/tenders")
                .header("Authorization", "Bearer " + buyerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidBody))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));
    }
}
