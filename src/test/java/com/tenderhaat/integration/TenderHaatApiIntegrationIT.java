package com.tenderhaat.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.DecisionType;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.repository.BidRepository;
import com.tenderhaat.domain.repository.ContractAwardRepository;
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.integration.fixture.AbstractControllerIntegrationTest;
import com.tenderhaat.integration.fixture.IntegrationTestFixtures.TestActor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end PostgreSQL-backed controller integration tests verifying HTTP routing,
 * Spring Security RBAC, buyer/supplier ownership, sealed-bid confidentiality,
 * deadline enforcement, evaluation access, approval ownership, and contract awards.
 */
class TenderHaatApiIntegrationIT extends AbstractControllerIntegrationTest {

    @Autowired
    private Clock clock;

    @Autowired
    private TenderRepository tenderRepository;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private ContractAwardRepository contractAwardRepository;

    @Test
    void registerLoginMeAndLogoutEnforcesRoleRulesAndTokenRevocation() throws Exception {
        performPost(
            "/api/auth/register",
            new RegisterPayload("Public Admin", "public.admin@api.test", "StrongPassword#2026", "ADMIN", "Admin Org"),
            null
        )
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.status").value(403));

        performPost(
            "/api/auth/register",
            new RegisterPayload("API Buyer", "api.buyer@works.test", "StrongPassword#2026", "BUYER", "Works Authority"),
            null
        )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.role").value("BUYER"))
            .andExpect(jsonPath("$.companyName").value("Works Authority"));

        performPost(
            "/api/auth/register",
            new RegisterPayload("API Seller", "api.seller@delta.test", "StrongPassword#2026", "SELLER", "Delta Supply"),
            null
        )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.role").value("SELLER"));

        MvcResult loginResult = performPost(
            "/api/auth/login",
            new LoginPayload("api.buyer@works.test", "StrongPassword#2026"),
            null
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tokenType").value("Bearer"))
            .andExpect(jsonPath("$.user.role").value("BUYER"))
            .andReturn();

        String token = readJson(loginResult).get("token").asText();

        performGet("/api/auth/me", token)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.email").value("api.buyer@works.test"))
            .andExpect(jsonPath("$.role").value("BUYER"))
            .andExpect(jsonPath("$.authenticated").value(true));

        performPost("/api/auth/logout", null, token)
            .andExpect(status().isNoContent());

        performGet("/api/auth/me", token)
            .andExpect(status().isUnauthorized());
    }

    @Test
    void unauthorizedAndNonBuyerRolesCannotCreateOrManageTenders() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.create@works.test", "Buyer Create", "Works One");
        TestActor seller = fixtures.registerAndAuthenticateSeller("seller.create@delta.test", "Seller Create", "Delta One");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        CreateTenderPayload validTender = new CreateTenderPayload(
            "TH-API-101",
            "Campus Network Core Switches",
            "Supply and install 24 managed L3 switches with 5-year support.",
            clock.instant().plus(5, ChronoUnit.DAYS),
            new BigDecimal("120000.00")
        );

        performPost("/api/tenders", validTender, null)
            .andExpect(status().isUnauthorized());
        performPost("/api/tenders", validTender, seller.token())
            .andExpect(status().isForbidden());
        performPost("/api/tenders", validTender, admin.token())
            .andExpect(status().isForbidden());

        MvcResult created = performPost("/api/tenders", validTender, buyer.token())
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.tenderCode").value("TH-API-101"))
            .andExpect(jsonPath("$.status").value("DRAFT"))
            .andExpect(jsonPath("$.biddingOpen").value(false))
            .andReturn();
        long tenderId = readJson(created).get("id").asLong();

        performGet("/api/tenders/mine", seller.token()).andExpect(status().isForbidden());
        performGet("/api/tenders/mine", admin.token()).andExpect(status().isForbidden());
        performPost("/api/tenders/" + tenderId + "/publish", null, seller.token()).andExpect(status().isForbidden());
        performPost("/api/tenders/" + tenderId + "/publish", null, admin.token()).andExpect(status().isForbidden());
        performPut(
            "/api/tenders/" + tenderId,
            new UpdateTenderPayload(
                "Updated Title",
                "Updated detailed technical specification text",
                clock.instant().plus(6, ChronoUnit.DAYS),
                new BigDecimal("130000.00")
            ),
            seller.token()
        ).andExpect(status().isForbidden());
        performDelete("/api/tenders/" + tenderId, admin.token()).andExpect(status().isForbidden());

        performPost(
            "/api/tenders",
            new CreateTenderPayload("TH-BAD", "No", "too short", clock.instant().plus(1, ChronoUnit.DAYS), BigDecimal.ZERO),
            buyer.token()
        ).andExpect(status().isBadRequest());
    }

    @Test
    void enforcesPublicVisibilityAndBuyerOwnershipAcrossTenderOperations() throws Exception {
        TestActor buyerA = fixtures.registerAndAuthenticateBuyer("buyera.own@works.test", "Buyer A", "Authority A");
        TestActor buyerB = fixtures.registerAndAuthenticateBuyer("buyerb.own@works.test", "Buyer B", "Authority B");
        TestActor seller = fixtures.registerAndAuthenticateSeller("seller.own@sup.test", "Seller", "Supplier Own");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender draft = fixtures.createTender(
            buyerA,
            "TH-OWN-DRAFT",
            "Private Draft Equipment",
            TenderStatus.DRAFT,
            clock.instant().plus(4, ChronoUnit.DAYS),
            new BigDecimal("50000.00")
        );
        Tender published = fixtures.createOpenPublishedTender(buyerA, new BigDecimal("95000.00"));
        Tender cancelled = fixtures.createTender(
            buyerA,
            "TH-OWN-CANCEL",
            "Cancelled Legacy Tender",
            TenderStatus.CANCELLED,
            clock.instant().plus(4, ChronoUnit.DAYS),
            new BigDecimal("40000.00")
        );

        // Public listing excludes DRAFT and CANCELLED
        performGet("/api/tenders", null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(published.getId()));

        // Draft visibility restricted to owning buyer only
        performGet("/api/tenders/" + draft.getId(), null).andExpect(status().isForbidden());
        performGet("/api/tenders/" + draft.getId(), seller.token()).andExpect(status().isForbidden());
        performGet("/api/tenders/" + draft.getId(), buyerB.token()).andExpect(status().isForbidden());
        performGet("/api/tenders/" + draft.getId(), admin.token()).andExpect(status().isForbidden());
        performGet("/api/tenders/" + draft.getId(), buyerA.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DRAFT"));

        // Cancelled visibility restricted to owning buyer or ADMIN
        performGet("/api/tenders/" + cancelled.getId(), null).andExpect(status().isForbidden());
        performGet("/api/tenders/" + cancelled.getId(), buyerB.token()).andExpect(status().isForbidden());
        performGet("/api/tenders/" + cancelled.getId(), admin.token()).andExpect(status().isOk());

        // Non-owning buyer cannot mutate or transition buyerA's tenders
        UpdateTenderPayload updatePayload = new UpdateTenderPayload(
            "Hijacked Draft",
            "Attempted update by unrelated buyer organization",
            clock.instant().plus(5, ChronoUnit.DAYS),
            new BigDecimal("55000.00")
        );
        performPut("/api/tenders/" + draft.getId(), updatePayload, buyerB.token()).andExpect(status().isForbidden());
        performDelete("/api/tenders/" + draft.getId(), buyerB.token()).andExpect(status().isForbidden());
        performPost("/api/tenders/" + draft.getId() + "/publish", null, buyerB.token()).andExpect(status().isForbidden());
        performPost("/api/tenders/" + published.getId() + "/cancel", new CancelPayload("Hijack"), buyerB.token())
            .andExpect(status().isForbidden());

        // Owning buyer can update and publish own draft
        performPut("/api/tenders/" + draft.getId(), updatePayload, buyerA.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.title").value("Hijacked Draft"));
        performPost("/api/tenders/" + draft.getId() + "/publish", null, buyerA.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PUBLISHED"))
            .andExpect(jsonPath("$.biddingOpen").value(true));
    }

    @Test
    void enforcesTenderClosingDeadlineAndLifecycleStateGuards() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.life@works.test", "Buyer Life", "Life Authority");
        Tender openTender = fixtures.createOpenPublishedTender(buyer, new BigDecimal("70000.00"));
        Tender expiredTender = fixtures.createExpiredPublishedTender(buyer, new BigDecimal("85000.00"));

        // Cannot close tender before its submission deadline
        performPost("/api/tenders/" + openTender.getId() + "/close", null, buyer.token())
            .andExpect(status().isConflict());

        // Cannot edit or delete a published tender
        performPut(
            "/api/tenders/" + openTender.getId(),
            new UpdateTenderPayload(
                "Edited Published",
                "Should fail because tender is already published",
                clock.instant().plus(8, ChronoUnit.DAYS),
                new BigDecimal("75000.00")
            ),
            buyer.token()
        ).andExpect(status().isConflict());
        performDelete("/api/tenders/" + openTender.getId(), buyer.token())
            .andExpect(status().isConflict());

        // Expired published tender closes cleanly
        performPost("/api/tenders/" + expiredTender.getId() + "/close", null, buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CLOSED"))
            .andExpect(jsonPath("$.biddingOpen").value(false));

        // Closed tender can still be cancelled before award
        performPost("/api/tenders/" + expiredTender.getId() + "/cancel", new CancelPayload("Budget deferred"), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void enforcesBidRoleRestrictionsAndBudgetCeiling() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.bidrole@works.test", "Buyer Role", "Role Authority");
        TestActor seller = fixtures.registerAndAuthenticateSeller("seller.bidrole@sup.test", "Seller Role", "Role Supplier");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender openTender = fixtures.createOpenPublishedTender(buyer, new BigDecimal("50000.00"));
        SubmitBidPayload validBid = new SubmitBidPayload(
            openTender.getId(),
            new BigDecimal("48000.00"),
            "Complete technical compliance and maintenance schedule."
        );

        performPost("/api/bids", validBid, null).andExpect(status().isUnauthorized());
        performPost("/api/bids", validBid, buyer.token()).andExpect(status().isForbidden());
        performPost("/api/bids", validBid, admin.token()).andExpect(status().isForbidden());
        performGet("/api/bids/mine", buyer.token()).andExpect(status().isForbidden());

        // Exceeds tender estimated budget
        performPost(
            "/api/bids",
            new SubmitBidPayload(openTender.getId(), new BigDecimal("50000.01"), "Over-budget proposal text."),
            seller.token()
        ).andExpect(status().isBadRequest());

        // Valid seller submission succeeds
        performPost("/api/bids", validBid, seller.token())
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("SUBMITTED"))
            .andExpect(jsonPath("$.amount").value(48000.00));

        performGet("/api/bids/mine", seller.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].tenderId").value(openTender.getId()));
    }

    @Test
    void rejectsDuplicateActiveBidAndSupportsUpdateWithdrawAndResubmitBeforeDeadline() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.dup@works.test", "Buyer Dup", "Dup Authority");
        TestActor seller = fixtures.registerAndAuthenticateSeller("seller.dup@sup.test", "Seller Dup", "Dup Supplier");
        Tender openTender = fixtures.createOpenPublishedTender(buyer, new BigDecimal("100000.00"));

        MvcResult submitResult = performPost(
            "/api/bids",
            new SubmitBidPayload(openTender.getId(), new BigDecimal("88000.00"), "Initial compliant proposal."),
            seller.token()
        )
            .andExpect(status().isCreated())
            .andReturn();
        long bidId = readJson(submitResult).get("id").asLong();

        // Duplicate active bid from same supplier org returns 409 Conflict
        performPost(
            "/api/bids",
            new SubmitBidPayload(openTender.getId(), new BigDecimal("84000.00"), "Duplicate bid attempt."),
            seller.token()
        ).andExpect(status().isConflict());

        // Seller updates own bid before deadline
        performPut(
            "/api/bids/" + bidId,
            new UpdateBidPayload(new BigDecimal("85000.00"), "Revised technical proposal with extended warranty."),
            seller.token()
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.amount").value(85000.00));

        // Seller withdraws own bid
        performDelete("/api/bids/" + bidId, seller.token())
            .andExpect(status().isNoContent());

        // Cannot update or withdraw an already withdrawn bid
        performPut(
            "/api/bids/" + bidId,
            new UpdateBidPayload(new BigDecimal("83000.00"), "Post-withdraw edit attempt."),
            seller.token()
        ).andExpect(status().isConflict());
        performDelete("/api/bids/" + bidId, seller.token())
            .andExpect(status().isConflict());

        // Can resubmit before deadline, reactivating the unique (tender_id, supplier_org_id) row
        performPost(
            "/api/bids",
            new SubmitBidPayload(openTender.getId(), new BigDecimal("82000.00"), "Resubmitted final proposal."),
            seller.token()
        )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.id").value(bidId))
            .andExpect(jsonPath("$.status").value("SUBMITTED"))
            .andExpect(jsonPath("$.amount").value(82000.00));
        assertEquals(1L, bidRepository.count());
    }

    @Test
    void enforcesDeadlinesAndClosedStateOnBidSubmissionUpdateAndWithdrawal() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.dl@works.test", "Buyer DL", "Deadline Authority");
        TestActor seller = fixtures.registerAndAuthenticateSeller("seller.dl@sup.test", "Seller DL", "Deadline Supplier");

        Tender draftTender = fixtures.createTender(
            buyer,
            "TH-DL-DRAFT",
            "Draft Tender",
            TenderStatus.DRAFT,
            clock.instant().plus(3, ChronoUnit.DAYS),
            new BigDecimal("50000.00")
        );
        Tender expiredPublished = fixtures.createExpiredPublishedTender(buyer, new BigDecimal("50000.00"));
        Tender closedTender = fixtures.createClosedTender(buyer, new BigDecimal("50000.00"));
        Bid closedBid = fixtures.createBid(closedTender, seller, new BigDecimal("42000.00"), BidStatus.SUBMITTED);

        performPost(
            "/api/bids",
            new SubmitBidPayload(draftTender.getId(), new BigDecimal("40000.00"), "Bid on draft tender."),
            seller.token()
        ).andExpect(status().isConflict());

        performPost(
            "/api/bids",
            new SubmitBidPayload(expiredPublished.getId(), new BigDecimal("40000.00"), "Late bid after deadline."),
            seller.token()
        ).andExpect(status().isConflict());

        performPut(
            "/api/bids/" + closedBid.getId(),
            new UpdateBidPayload(new BigDecimal("39000.00"), "Late edit after close."),
            seller.token()
        ).andExpect(status().isConflict());

        performDelete("/api/bids/" + closedBid.getId(), seller.token())
            .andExpect(status().isConflict());
    }

    @Test
    void protectsSealedBidConfidentialityUntilDeadlineAndTenderClosure() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.seal@works.test", "Buyer Seal", "Seal Authority");
        TestActor otherBuyer = fixtures.registerAndAuthenticateBuyer("other.seal@works.test", "Other Buyer", "Other Authority");
        TestActor sellerOne = fixtures.registerAndAuthenticateSeller("s1.seal@sup.test", "Seller One", "Seal Supplier 1");
        TestActor sellerTwo = fixtures.registerAndAuthenticateSeller("s2.seal@sup.test", "Seller Two", "Seal Supplier 2");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender openTender = fixtures.createOpenPublishedTender(buyer, new BigDecimal("100000.00"));
        Bid bidOne = fixtures.createBid(openTender, sellerOne, new BigDecimal("91000.00"), BidStatus.SUBMITTED);
        fixtures.createBid(openTender, sellerTwo, new BigDecimal("89000.00"), BidStatus.SUBMITTED);

        // Competitor cannot inspect, edit, or withdraw sellerOne's bid
        performGet("/api/bids/" + bidOne.getId(), sellerTwo.token()).andExpect(status().isForbidden());
        performPut(
            "/api/bids/" + bidOne.getId(),
            new UpdateBidPayload(new BigDecimal("70000.00"), "Competitor tamper attempt."),
            sellerTwo.token()
        ).andExpect(status().isForbidden());
        performDelete("/api/bids/" + bidOne.getId(), sellerTwo.token()).andExpect(status().isForbidden());

        // SellerOne can read own bid
        performGet("/api/bids/" + bidOne.getId(), sellerOne.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.amount").value(91000.00));

        // Buyer and Admin cannot open sealed bids while tender is PUBLISHED before deadline
        performGet("/api/bids/tender/" + openTender.getId(), buyer.token()).andExpect(status().isForbidden());
        performGet("/api/bids/tender/" + openTender.getId(), admin.token()).andExpect(status().isForbidden());
        performGet("/api/bids/" + bidOne.getId(), buyer.token()).andExpect(status().isForbidden());
        performGet("/api/bids/" + bidOne.getId(), admin.token()).andExpect(status().isForbidden());

        // Even if status is CLOSED, future submission deadline still blocks opening
        Tender closedEarly = fixtures.createTender(
            buyer,
            "TH-SEAL-EARLY",
            "Closed Before Deadline",
            TenderStatus.CLOSED,
            clock.instant().plus(2, ChronoUnit.HOURS),
            new BigDecimal("100000.00")
        );
        fixtures.createBid(closedEarly, sellerOne, new BigDecimal("85000.00"), BidStatus.SUBMITTED);
        performGet("/api/bids/tender/" + closedEarly.getId(), buyer.token()).andExpect(status().isForbidden());

        // Once deadline passes and tender is CLOSED, owning buyer and admin see active (non-withdrawn) bids
        Tender closedExpired = fixtures.createClosedTender(buyer, new BigDecimal("100000.00"));
        Bid openedBid = fixtures.createBid(closedExpired, sellerOne, new BigDecimal("87000.00"), BidStatus.SUBMITTED);
        fixtures.createBid(closedExpired, sellerTwo, new BigDecimal("80000.00"), BidStatus.WITHDRAWN);

        performGet("/api/bids/tender/" + closedExpired.getId(), otherBuyer.token()).andExpect(status().isForbidden());
        performGet("/api/bids/tender/" + closedExpired.getId(), sellerOne.token()).andExpect(status().isForbidden());

        performGet("/api/bids/tender/" + closedExpired.getId(), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(openedBid.getId()));

        performGet("/api/bids/tender/" + closedExpired.getId(), admin.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].id").value(openedBid.getId()));
    }

    @Test
    void enforcesEvaluationAccessControlAndPreClosureGuards() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.ev@works.test", "Buyer Eval", "Eval Authority");
        TestActor otherBuyer = fixtures.registerAndAuthenticateBuyer("other.ev@works.test", "Other Eval", "Other Eval Authority");
        TestActor seller = fixtures.registerAndAuthenticateSeller("seller.ev@sup.test", "Seller Eval", "Eval Supplier");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender openTender = fixtures.createOpenPublishedTender(buyer, new BigDecimal("100000.00"));
        Bid openBid = fixtures.createBid(openTender, seller, new BigDecimal("90000.00"), BidStatus.SUBMITTED);

        performPost(
            "/api/evaluations",
            new EvalPayload(openBid.getId(), "85.00", "85.00", true, "Pre-closure"),
            admin.token()
        ).andExpect(status().isConflict());
        performGet("/api/evaluations/tender/" + openTender.getId(), admin.token()).andExpect(status().isForbidden());
        performGet("/api/evaluations/tender/" + openTender.getId() + "/ranking", buyer.token())
            .andExpect(status().isForbidden());

        Tender closedTender = fixtures.createClosedTender(buyer, new BigDecimal("100000.00"));
        Bid closedBid = fixtures.createBid(closedTender, seller, new BigDecimal("88000.00"), BidStatus.SUBMITTED);

        // Non-admin roles cannot create, update, or delete evaluations
        EvalPayload evalPayload = new EvalPayload(closedBid.getId(), "88.00", "84.00", true, "Meets SLA");
        performPost("/api/evaluations", evalPayload, buyer.token()).andExpect(status().isForbidden());
        performPost("/api/evaluations", evalPayload, seller.token()).andExpect(status().isForbidden());

        MvcResult evalRes = performPost("/api/evaluations", evalPayload, admin.token())
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.bidStatus").value("QUALIFIED"))
            .andReturn();
        long evalId = readJson(evalRes).get("id").asLong();

        // Duplicate evaluation by same evaluator blocked
        performPost("/api/evaluations", evalPayload, admin.token()).andExpect(status().isConflict());

        // Seller and unrelated buyer blocked from viewing evaluations and rankings
        performGet("/api/evaluations/" + evalId, seller.token()).andExpect(status().isForbidden());
        performGet("/api/evaluations/tender/" + closedTender.getId(), seller.token()).andExpect(status().isForbidden());
        performGet("/api/evaluations/tender/" + closedTender.getId() + "/ranking", seller.token())
            .andExpect(status().isForbidden());
        performGet("/api/evaluations/tender/" + closedTender.getId(), otherBuyer.token())
            .andExpect(status().isForbidden());
        performGet("/api/evaluations/tender/" + closedTender.getId() + "/ranking", otherBuyer.token())
            .andExpect(status().isForbidden());

        // Owning buyer can inspect evaluations and rankings
        performGet("/api/evaluations/tender/" + closedTender.getId(), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1));
        performGet("/api/evaluations/tender/" + closedTender.getId() + "/ranking", buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.rankings[0].bidId").value(closedBid.getId()));

        performPut(
            "/api/evaluations/" + evalId,
            new UpdateEvalPayload("90.00", "86.00", true, "Verified certs"),
            buyer.token()
        ).andExpect(status().isForbidden());
        performDelete("/api/evaluations/" + evalId, seller.token()).andExpect(status().isForbidden());
    }

    @Test
    void enforcesApprovalOwnershipAndRecommendationJustificationRules() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.app@works.test", "Buyer App", "App Authority");
        TestActor otherBuyer = fixtures.registerAndAuthenticateBuyer("other.app@works.test", "Other App", "Other App Authority");
        TestActor sellerOne = fixtures.registerAndAuthenticateSeller("s1.app@sup.test", "Seller 1", "App Sup 1");
        TestActor sellerTwo = fixtures.registerAndAuthenticateSeller("s2.app@sup.test", "Seller 2", "App Sup 2");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender closedTender = fixtures.createClosedTender(buyer, new BigDecimal("100000.00"));
        Bid topBid = fixtures.createBid(closedTender, sellerOne, new BigDecimal("80000.00"), BidStatus.SUBMITTED);
        Bid secondBid = fixtures.createBid(closedTender, sellerTwo, new BigDecimal("85000.00"), BidStatus.SUBMITTED);

        performPost("/api/evaluations", new EvalPayload(topBid.getId(), "92.00", "90.00", true, "Top"), admin.token())
            .andExpect(status().isCreated());
        performPost("/api/evaluations", new EvalPayload(secondBid.getId(), "78.00", "76.00", true, "Second"), admin.token())
            .andExpect(status().isCreated());

        // Non-admin cannot recommend winner
        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), topBid.getId(), "WEIGHTED_SCORE", "Buyer try"),
            buyer.token()
        ).andExpect(status().isForbidden());

        // Recommending non-top bid without comments rejected
        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), secondBid.getId(), "WEIGHTED_SCORE", "   "),
            admin.token()
        ).andExpect(status().isBadRequest());

        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), topBid.getId(), "WEIGHTED_SCORE", "Highest composite score"),
            admin.token()
        ).andExpect(status().isCreated());

        // Unrelated buyer sees no pending approvals and is forbidden from viewing/approving/rejecting
        performGet("/api/approvals/pending", otherBuyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
        performGet("/api/approvals/tender/" + closedTender.getId(), otherBuyer.token()).andExpect(status().isForbidden());
        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Hijack"), otherBuyer.token())
            .andExpect(status().isForbidden());
        performPost("/api/approvals/" + closedTender.getId() + "/reject", new RejectPayload(DecisionType.RETURNED, "Hijack"), otherBuyer.token())
            .andExpect(status().isForbidden());

        // Admin and seller cannot approve
        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Admin"), admin.token())
            .andExpect(status().isForbidden());
        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Seller"), sellerOne.token())
            .andExpect(status().isForbidden());

        // Owning buyer sees pending recommendation and status
        performGet("/api/approvals/pending", buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].tenderId").value(closedTender.getId()));
        performGet("/api/approvals/tender/" + closedTender.getId(), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.progressStage").value("PENDING_APPROVAL"));
    }

    @Test
    void approvesAwardUpdatesStatesPreventsDuplicateAwardAndSecuresAuditLogs() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.aw@works.test", "Buyer Award", "Award Authority");
        TestActor otherBuyer = fixtures.registerAndAuthenticateBuyer("other.aw@works.test", "Other Award", "Other Award Auth");
        TestActor winnerSeller = fixtures.registerAndAuthenticateSeller("win.aw@sup.test", "Winner", "Winner Corp");
        TestActor runnerUpSeller = fixtures.registerAndAuthenticateSeller("lose.aw@sup.test", "Runner Up", "Runner Corp");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender closedTender = fixtures.createClosedTender(buyer, new BigDecimal("200000.00"));
        Bid winningBid = fixtures.createBid(closedTender, winnerSeller, new BigDecimal("145000.00"), BidStatus.SUBMITTED);
        Bid losingBid = fixtures.createBid(closedTender, runnerUpSeller, new BigDecimal("160000.00"), BidStatus.SUBMITTED);

        performPost("/api/evaluations", new EvalPayload(winningBid.getId(), "94.00", "90.00", true, "Best"), admin.token())
            .andExpect(status().isCreated());
        performPost("/api/evaluations", new EvalPayload(losingBid.getId(), "80.00", "75.00", true, "Acceptable"), admin.token())
            .andExpect(status().isCreated());
        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), winningBid.getId(), "WEIGHTED_SCORE", "Clear winner"),
            admin.token()
        ).andExpect(status().isCreated());

        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Board approved"), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tenderStatus").value("AWARDED"))
            .andExpect(jsonPath("$.progressStage").value("AWARDED"))
            .andExpect(jsonPath("$.award.winningBidId").value(winningBid.getId()))
            .andExpect(jsonPath("$.award.awardAmount").value(145000.00));

        Tender reloaded = tenderRepository.findById(closedTender.getId()).orElseThrow();
        assertEquals(TenderStatus.AWARDED, reloaded.getStatus());
        assertEquals(BidStatus.AWARDED, bidRepository.findById(winningBid.getId()).orElseThrow().getStatus());
        assertEquals(BidStatus.REJECTED, bidRepository.findById(losingBid.getId()).orElseThrow().getStatus());
        assertEquals(1L, contractAwardRepository.count());

        // Awarded tender cannot be cancelled or approved again
        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Repeat"), buyer.token())
            .andExpect(status().isConflict());
        performPost("/api/tenders/" + closedTender.getId() + "/cancel", new CancelPayload("Too late"), buyer.token())
            .andExpect(status().isConflict());

        // Award endpoints and scoped /mine visibility
        performGet("/api/awards/tender/" + closedTender.getId(), null).andExpect(status().isUnauthorized());
        performGet("/api/awards/tender/" + closedTender.getId(), winnerSeller.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.supplierOrgName").value("Winner Corp"));
        performGet("/api/awards/mine", winnerSeller.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1));
        performGet("/api/awards/mine", runnerUpSeller.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));

        // Audit logs accessible only to owning buyer and admin
        performGet("/api/audit/tender/" + closedTender.getId(), winnerSeller.token()).andExpect(status().isForbidden());
        performGet("/api/audit/tender/" + closedTender.getId(), otherBuyer.token()).andExpect(status().isForbidden());
        MvcResult auditResult = performGet("/api/audit/tender/" + closedTender.getId(), buyer.token())
            .andExpect(status().isOk())
            .andReturn();
        JsonNode auditEvents = readJson(auditResult);
        assertTrue(auditEvents.isArray() && auditEvents.size() >= 3);
        assertEquals("APPROVAL_APPROVED", auditEvents.get(0).get("action").asText());
    }

    @Test
    void blocksRecommendingDisqualifiedBidAndSupportsReturnForReEvaluation() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.re@works.test", "Buyer Re", "Re Authority");
        TestActor sellerOne = fixtures.registerAndAuthenticateSeller("s1.re@sup.test", "Seller 1 Re", "Re Sup 1");
        TestActor sellerTwo = fixtures.registerAndAuthenticateSeller("s2.re@sup.test", "Seller 2 Re", "Re Sup 2");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender closedTender = fixtures.createClosedTender(buyer, new BigDecimal("120000.00"));
        Bid bidOne = fixtures.createBid(closedTender, sellerOne, new BigDecimal("95000.00"), BidStatus.SUBMITTED);
        Bid bidTwo = fixtures.createBid(closedTender, sellerTwo, new BigDecimal("90000.00"), BidStatus.SUBMITTED);

        performPost("/api/evaluations", new EvalPayload(bidOne.getId(), "86.00", "82.00", true, "Qualified"), admin.token())
            .andExpect(status().isCreated());
        MvcResult evalTwoResult = performPost(
            "/api/evaluations",
            new EvalPayload(bidTwo.getId(), "55.00", "90.00", false, "Missing ISO certificate"),
            admin.token()
        ).andExpect(status().isCreated()).andReturn();
        long evalTwoId = readJson(evalTwoResult).get("id").asLong();

        // Disqualified bid cannot be recommended
        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), bidTwo.getId(), "LOWEST_PRICE", "Try disqualified"),
            admin.token()
        ).andExpect(status().isConflict());

        // Recommend bidOne, then owning buyer returns for re-evaluation
        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), bidOne.getId(), "WEIGHTED_SCORE", "Only qualified bid"),
            admin.token()
        ).andExpect(status().isCreated());

        performPost(
            "/api/approvals/" + closedTender.getId() + "/reject",
            new RejectPayload(DecisionType.RETURNED, "Seller 2 submitted valid ISO proof"),
            buyer.token()
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.progressStage").value("EVALUATING"));

        // Re-evaluate bidTwo as qualified with higher score and award it
        performPut(
            "/api/evaluations/" + evalTwoId,
            new UpdateEvalPayload("93.00", "92.00", true, "Verified ISO certificate"),
            admin.token()
        ).andExpect(status().isOk());

        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), bidTwo.getId(), "WEIGHTED_SCORE", "Re-evaluated top bid"),
            admin.token()
        ).andExpect(status().isCreated());

        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Approved after review"), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.award.winningBidId").value(bidTwo.getId()));
        assertFalse(tenderRepository.findById(closedTender.getId()).orElseThrow().getStatus() == TenderStatus.CLOSED);
    }

    private record RegisterPayload(String fullName, String email, String password, String role, String companyName) {}
    private record LoginPayload(String email, String password) {}
    private record CreateTenderPayload(String tenderCode, String title, String description, Instant submissionDeadline, BigDecimal estimatedBudget) {}
    private record UpdateTenderPayload(String title, String description, Instant submissionDeadline, BigDecimal estimatedBudget) {}
    private record CancelPayload(String reason) {}
    private record SubmitBidPayload(Long tenderId, BigDecimal amount, String technicalProposal) {}
    private record UpdateBidPayload(BigDecimal amount, String technicalProposal) {}
    private record EvalPayload(Long bidId, String technicalScore, String financialScore, boolean qualified, String remarks) {}
    private record UpdateEvalPayload(String technicalScore, String financialScore, boolean qualified, String remarks) {}
    private record RecommendPayload(Long tenderId, Long recommendedBidId, String algorithm, String comments) {}
    private record ApprovePayload(String comments) {}
    private record RejectPayload(DecisionType decision, String comments) {}
}
