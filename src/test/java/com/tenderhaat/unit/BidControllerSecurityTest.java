package com.tenderhaat.unit;

import com.tenderhaat.auth.JwtAuthenticationFilter;
import com.tenderhaat.auth.JwtService;
import com.tenderhaat.auth.RestAccessDeniedHandler;
import com.tenderhaat.auth.RestAuthenticationEntryPoint;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.GlobalExceptionHandler;
import com.tenderhaat.config.SecurityConfig;
import com.tenderhaat.config.TimeConfig;
import com.tenderhaat.controller.BidController;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.dto.BidDtos;
import com.tenderhaat.service.BidService;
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

@WebMvcTest(controllers = BidController.class)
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
class BidControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private BidService bidService;

    @Test
    void enforcesRoleGatesOnSubmitMineEditWithdrawAndTenderOpening() throws Exception {
        String buyerToken = jwtService.issue("buyer@example.test", SecurityRoles.BUYER);
        String sellerToken = jwtService.issue("seller@example.test", SecurityRoles.SELLER);
        String adminToken = jwtService.issue("admin@example.test", SecurityRoles.ADMIN);

        String validBody = """
            {
              "tenderId": 50,
              "amount": 15000.00,
              "technicalProposal": "Full vendor proposal with warranty and SLA details"
            }
            """;

        mockMvc.perform(post("/api/bids").contentType(MediaType.APPLICATION_JSON).content(validBody))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/bids").header("Authorization", "Bearer " + buyerToken)
                .contentType(MediaType.APPLICATION_JSON).content(validBody))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/bids").header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(validBody))
            .andExpect(status().isForbidden());

        var bidResponse = new BidDtos.BidResponse(
            1L,
            50L,
            "TH-2026-50",
            "Server Hardware",
            20L,
            "Padma Tech",
            102L,
            "Seller One",
            new BigDecimal("15000.00"),
            "Full vendor proposal with warranty and SLA details",
            BidStatus.SUBMITTED,
            Instant.parse("2026-12-05T02:00:00Z")
        );
        when(bidService.submitBid(any())).thenReturn(bidResponse);
        when(bidService.listOwnBids()).thenReturn(List.of(bidResponse));
        when(bidService.updateBid(eq(1L), any())).thenReturn(bidResponse);
        when(bidService.getOpenedBidsForTender(50L)).thenReturn(List.of(bidResponse));

        mockMvc.perform(post("/api/bids").header("Authorization", "Bearer " + sellerToken)
                .contentType(MediaType.APPLICATION_JSON).content(validBody))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("SUBMITTED"));

        mockMvc.perform(get("/api/bids/mine").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/bids/mine").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(1));

        String updateBody = """
            {
              "amount": 14500.00,
              "technicalProposal": "Updated vendor proposal with extended support"
            }
            """;
        mockMvc.perform(put("/api/bids/1").header("Authorization", "Bearer " + buyerToken)
                .contentType(MediaType.APPLICATION_JSON).content(updateBody))
            .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/bids/1").header("Authorization", "Bearer " + sellerToken)
                .contentType(MediaType.APPLICATION_JSON).content(updateBody))
            .andExpect(status().isOk());

        mockMvc.perform(delete("/api/bids/1").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/bids/1").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isNoContent());

        // Seller cannot open tender bids; Buyer and Admin pass route gate to service-level confidentiality checks
        mockMvc.perform(get("/api/bids/tender/50").header("Authorization", "Bearer " + sellerToken))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/bids/tender/50").header("Authorization", "Bearer " + buyerToken))
            .andExpect(status().isOk());
        mockMvc.perform(get("/api/bids/tender/50").header("Authorization", "Bearer " + adminToken))
            .andExpect(status().isOk());
    }

    @Test
    void submitBidRejectsInvalidPayloadWith400() throws Exception {
        String sellerToken = jwtService.issue("seller@example.test", SecurityRoles.SELLER);
        String invalidBody = """
            {
              "tenderId": 50,
              "amount": 0,
              "technicalProposal": "short"
            }
            """;

        mockMvc.perform(post("/api/bids")
                .header("Authorization", "Bearer " + sellerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidBody))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.status").value(400));
    }
}
