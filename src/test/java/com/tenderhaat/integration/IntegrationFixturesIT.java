package com.tenderhaat.integration;

import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.integration.fixture.AbstractControllerIntegrationTest;
import com.tenderhaat.integration.fixture.IntegrationTestFixtures.TestActor;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class IntegrationFixturesIT extends AbstractControllerIntegrationTest {

    @Test
    void actuatorHealthReportsUpWithPostgresAndFlywayReady() throws Exception {
        performGet("/actuator/health", null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void fixturesProvisionActorsTendersAndBidsAgainstPostgres() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer(
            "fixture.buyer@kuet.test",
            "Fixture Buyer",
            "Fixture Buyer Authority"
        );
        TestActor seller = fixtures.registerAndAuthenticateSeller(
            "fixture.seller@delta.test",
            "Fixture Seller",
            "Fixture Supplier Ltd"
        );
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        assertNotNull(admin.token());
        Tender published = fixtures.createOpenPublishedTender(buyer, new BigDecimal("80000.00"));
        Tender draft = fixtures.createTender(
            buyer,
            "TH-FIX-DRAFT-1",
            "Internal Draft Tender",
            TenderStatus.DRAFT,
            published.getSubmissionDeadline(),
            new BigDecimal("40000.00")
        );
        Bid bid = fixtures.createBid(published, seller, new BigDecimal("76000.00"), BidStatus.SUBMITTED);
        assertEquals(BidStatus.SUBMITTED, bid.getStatus());

        performGet("/api/tenders", null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(published.getId()));

        performGet("/api/tenders/" + draft.getId(), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DRAFT"));

        performGet("/api/tenders/" + draft.getId(), seller.token())
            .andExpect(status().isForbidden());
    }
}
