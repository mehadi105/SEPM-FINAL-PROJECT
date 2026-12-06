package com.tenderhaat.unit;

import com.tenderhaat.auth.JwtAuthenticationFilter;
import com.tenderhaat.auth.JwtService;
import com.tenderhaat.auth.RestAccessDeniedHandler;
import com.tenderhaat.auth.RestAuthenticationEntryPoint;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.GlobalExceptionHandler;
import com.tenderhaat.config.SecurityConfig;
import com.tenderhaat.config.TimeConfig;
import com.tenderhaat.controller.ApprovalController;
import com.tenderhaat.controller.AuditController;
import com.tenderhaat.controller.AwardController;
import com.tenderhaat.controller.EvaluationController;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.DecisionType;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.dto.ApprovalDtos;
import com.tenderhaat.dto.EvaluationDtos;
import com.tenderhaat.dto.EvaluationDtos.DerivedEvaluationStage;
import com.tenderhaat.pattern.ScoringAlgorithm;
import com.tenderhaat.service.ApprovalService;
import com.tenderhaat.service.EvaluationService;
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

@WebMvcTest(controllers = {
    EvaluationController.class,
    ApprovalController.class,
    AwardController.class,
    AuditController.class
})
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
class EvaluationAndApprovalControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private EvaluationService evaluationService;

    @MockitoBean
    private ApprovalService approvalService;

    @Test
    void enforcesAdminAndBuyerRoleGatesAcrossEvaluationAndApprovalRoutes() throws Exception {
        String adminToken = jwtService.issue("admin@example.test", SecurityRoles.ADMIN);
        String buyerToken = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);
        String sellerToken = jwtService.issue("seller@example.test", SecurityRoles.SELLER);

        var evalResponse = new EvaluationDtos.EvaluationResponse(
            1L, 50L, 100L, 20L, "Delta Builders", 1L, "Admin",
            new BigDecimal("88.00"), new BigDecimal("82.00"), BidStatus.QUALIFIED,
            "Strong proposal", Instant.parse("2026-12-05T02:00:00Z")
        );
        when(evaluationService.createEvaluation(any())).thenReturn(evalResponse);
        when(evaluationService.updateEvaluation(eq(1L), any())).thenReturn(evalResponse);
        when(evaluationService.listEvaluationsForTender(50L)).thenReturn(List.of(evalResponse));

        String evalBody = """
            {
              "bidId": 100,
              "technicalScore": 88.00,
              "financialScore": 82.00,
              "qualified": true,
              "remarks": "Strong proposal"
            }
            """;
        mockMvc.perform(post("/api/evaluations").contentType(MediaType.APPLICATION_JSON).content(evalBody))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/evaluations").header("Authorization", "Bearer " + buyerToken)
                .contentType(MediaType.APPLICATION_JSON).content(evalBody))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/evaluations").header("Authorization", "Bearer " + sellerToken)
                .contentType(MediaType.APPLICATION_JSON).content(evalBody))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/evaluations").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(evalBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.bidStatus").value("QUALIFIED"));

        String updateBody = """
            {
              "technicalScore": 91.00,
              "financialScore": 84.00,
              "qualified": true,
              "remarks": "Updated"
            }
            """;
        mockMvc.perform(put("/api/evaluations/1").header("Authorization", "Bearer " + buyerToken)
                .contentType(MediaType.APPLICATION_JSON).content(updateBody))
            .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/evaluations/1").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(updateBody))
            .andExpect(status().isOk());

        mockMvc.perform(delete("/api/evaluations/1").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/evaluations/1").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/evaluations/tender/50").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/evaluations/tender/50").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk());

        // Approvals: ADMIN recommends, BUYER reads pending & approves/rejects
        String recommendBody = """
            {
              "tenderId": 50,
              "recommendedBidId": 100,
              "algorithm": "WEIGHTED_SCORE",
              "comments": "Top ranked"
            }
            """;
        when(approvalService.recommendWinner(any())).thenReturn(new ApprovalDtos.RecommendationView(
            50L, "TH-50", 100L, 20L, "Delta Builders", new BigDecimal("80000.00"),
            ScoringAlgorithm.WEIGHTED_SCORE, new BigDecimal("85.60"), "Top ranked", "Admin", Instant.now()
        ));
        mockMvc.perform(post("/api/approvals").header("Authorization", "Bearer " + buyerToken)
                .contentType(MediaType.APPLICATION_JSON).content(recommendBody))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/approvals").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(recommendBody))
            .andExpect(status().isCreated());

        when(approvalService.listPendingApprovalsForBuyer()).thenReturn(List.of());
        mockMvc.perform(get("/api/approvals/pending").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/approvals/pending").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk());

        var outcome = new ApprovalDtos.ApprovalOutcomeResponse(
            new ApprovalDtos.ApprovalDecisionView(1L, 50L, 2L, "Buyer", DecisionType.APPROVED, "OK", Instant.now()),
            new ApprovalDtos.AwardResponse(
                10L, 50L, "TH-50", "Grid", 10L, "Owner", 100L, 20L, "Delta Builders",
                new BigDecimal("80000.00"), 2L, "Buyer", Instant.now()
            ),
            TenderStatus.AWARDED,
            DerivedEvaluationStage.AWARDED
        );
        when(approvalService.approveRecommendation(eq(50L), any())).thenReturn(outcome);
        mockMvc.perform(post("/api/approvals/50/approve").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/approvals/50/approve").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/approvals/50/approve").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tenderStatus").value("AWARDED"));

        mockMvc.perform(post("/api/approvals/50/reject")
                .header("Authorization", "Bearer " + buyerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"comments\":\"\"}"))
            .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/audit/tender/50").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/audit/tender/50").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk());
    }
}
