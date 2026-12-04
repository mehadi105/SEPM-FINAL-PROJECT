package com.tenderhaat.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.ContractAward;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.repository.ApprovalDecisionRepository;
import com.tenderhaat.domain.repository.AuditLogRepository;
import com.tenderhaat.domain.repository.BidRepository;
import com.tenderhaat.domain.repository.ContractAwardRepository;
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.dto.ApprovalDtos;
import com.tenderhaat.events.NotificationChannel;
import com.tenderhaat.events.NotificationMessage;
import com.tenderhaat.integration.fixture.AbstractControllerIntegrationTest;
import com.tenderhaat.integration.fixture.IntegrationTestFixtures.TestActor;
import com.tenderhaat.service.ApprovalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(EvaluationApprovalAwardIT.NotificationRecorderConfig.class)
class EvaluationApprovalAwardIT extends AbstractControllerIntegrationTest {

    @TestConfiguration
    static class NotificationRecorderConfig {
        @Bean
        RecordingNotificationChannel recordingNotificationChannel() {
            return new RecordingNotificationChannel();
        }
    }

    static class RecordingNotificationChannel implements NotificationChannel {
        private final List<NotificationMessage> messages = new CopyOnWriteArrayList<>();

        @Override
        public void send(NotificationMessage message) {
            messages.add(message);
        }

        void clear() {
            messages.clear();
        }

        List<NotificationMessage> messages() {
            return List.copyOf(messages);
        }
    }

    @Autowired
    private RecordingNotificationChannel notificationChannel;

    @Autowired
    private TenderRepository tenderRepository;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private ApprovalDecisionRepository approvalDecisionRepository;

    @Autowired
    private ContractAwardRepository contractAwardRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ApprovalService approvalService;

    @BeforeEach
    void clearRecordedNotifications() {
        notificationChannel.clear();
    }

    @Test
    void fullPostClosureEvaluationRecommendationApprovalAwardAndNotificationFlow() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.eval@works.test", "Buyer Lead", "Works Dept");
        TestActor sellerOne = fixtures.registerAndAuthenticateSeller("s1.eval@delta.test", "Seller One", "Delta Co");
        TestActor sellerTwo = fixtures.registerAndAuthenticateSeller("s2.eval@omega.test", "Seller Two", "Omega Co");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender closedTender = fixtures.createClosedTender(buyer, new BigDecimal("200000.00"));
        Bid bidOne = fixtures.createBid(closedTender, sellerOne, new BigDecimal("150000.00"), BidStatus.SUBMITTED);
        Bid bidTwo = fixtures.createBid(closedTender, sellerTwo, new BigDecimal("140000.00"), BidStatus.SUBMITTED);

        // ADMIN evaluates both bids
        performPost("/api/evaluations", new EvalPayload(bidOne.getId(), "92.00", "85.00", true, "Excellent SLA"), admin.token())
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.bidStatus").value("QUALIFIED"));

        performPost("/api/evaluations", new EvalPayload(bidTwo.getId(), "72.00", "90.00", true, "Lower price, basic SLA"), admin.token())
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.bidStatus").value("QUALIFIED"));

        // Strategy comparison: WEIGHTED_SCORE picks bidOne (89.20 vs 79.20), LOWEST_PRICE picks bidTwo (100.00 vs 93.33)
        performGet("/api/evaluations/tender/" + closedTender.getId() + "/ranking?algorithm=WEIGHTED_SCORE", admin.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.progressStage").value("EVALUATING"))
            .andExpect(jsonPath("$.rankings[0].bidId").value(bidOne.getId()))
            .andExpect(jsonPath("$.rankings[0].totalScore").value(89.2));

        performGet("/api/evaluations/tender/" + closedTender.getId() + "/ranking?algorithm=LOWEST_PRICE", admin.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.rankings[0].bidId").value(bidTwo.getId()))
            .andExpect(jsonPath("$.rankings[0].totalScore").value(100.0));

        // ADMIN recommends top weighted bid
        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), bidOne.getId(), "WEIGHTED_SCORE", "Highest composite score"),
            admin.token()
        )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.recommendedBidId").value(bidOne.getId()));

        // Owning BUYER sees pending approval
        performGet("/api/approvals/pending", buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].tenderId").value(closedTender.getId()))
            .andExpect(jsonPath("$[0].recommendedBidId").value(bidOne.getId()));

        // Owning BUYER approves -> single ContractAward created, Tender -> AWARDED
        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Approved by board"), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.tenderStatus").value("AWARDED"))
            .andExpect(jsonPath("$.progressStage").value("AWARDED"))
            .andExpect(jsonPath("$.award.winningBidId").value(bidOne.getId()))
            .andExpect(jsonPath("$.award.awardAmount").value(150000.00));

        Tender reloadedTender = tenderRepository.findById(closedTender.getId()).orElseThrow();
        assertEquals(TenderStatus.AWARDED, reloadedTender.getStatus());
        assertEquals(BidStatus.AWARDED, bidRepository.findById(bidOne.getId()).orElseThrow().getStatus());
        assertEquals(BidStatus.REJECTED, bidRepository.findById(bidTwo.getId()).orElseThrow().getStatus());
        assertEquals(1L, contractAwardRepository.count());

        // Award endpoint and audit events
        performGet("/api/awards/tender/" + closedTender.getId(), sellerOne.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.supplierOrgName").value("Delta Co"));

        performGet("/api/audit/tender/" + closedTender.getId(), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].action").value("APPROVAL_APPROVED"));

        // Observer dispatched notifications after transaction commits
        List<String> eventTypes = notificationChannel.messages().stream()
            .map(NotificationMessage::eventType)
            .toList();
        assertTrue(eventTypes.contains("RECOMMENDATION_SUBMITTED"));
        assertTrue(eventTypes.contains("DECISION_APPROVED"));
        assertTrue(eventTypes.contains("CONTRACT_AWARDED"));
        assertTrue(eventTypes.contains("BUYER_AWARD_CONFIRMED"));
    }

    @Test
    void blocksPreClosureEvaluationAndSupportsBuyerRejectReEvaluationLoop() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.loop@works.test", "Buyer Loop", "Loop Authority");
        TestActor otherBuyer = fixtures.registerAndAuthenticateBuyer("other.loop@works.test", "Other Buyer", "Other Authority");
        TestActor sellerOne = fixtures.registerAndAuthenticateSeller("s1.loop@sup.test", "Seller 1", "Sup 1");
        TestActor sellerTwo = fixtures.registerAndAuthenticateSeller("s2.loop@sup.test", "Seller 2", "Sup 2");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender openTender = fixtures.createOpenPublishedTender(buyer, new BigDecimal("100000.00"));
        Bid preCloseBid = fixtures.createBid(openTender, sellerOne, new BigDecimal("90000.00"), BidStatus.SUBMITTED);
        performPost("/api/evaluations", new EvalPayload(preCloseBid.getId(), "80.00", "80.00", true, "Too early"), admin.token())
            .andExpect(status().isConflict());

        Tender closedTender = fixtures.createClosedTender(buyer, new BigDecimal("100000.00"));
        Bid bidOne = fixtures.createBid(closedTender, sellerOne, new BigDecimal("90000.00"), BidStatus.SUBMITTED);
        Bid bidTwo = fixtures.createBid(closedTender, sellerTwo, new BigDecimal("85000.00"), BidStatus.SUBMITTED);

        MvcResult evalOneResult = performPost(
            "/api/evaluations",
            new EvalPayload(bidOne.getId(), "90.00", "80.00", true, "Initial"),
            admin.token()
        ).andExpect(status().isCreated()).andReturn();
        Long evalOneId = readJson(evalOneResult).get("id").asLong();

        performPost("/api/evaluations", new EvalPayload(bidTwo.getId(), "82.00", "88.00", true, "Initial 2"), admin.token())
            .andExpect(status().isCreated());

        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), bidOne.getId(), "WEIGHTED_SCORE", "Pick 1"),
            admin.token()
        ).andExpect(status().isCreated());

        // Non-owning buyer cannot approve or reject
        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Hijack"), otherBuyer.token())
            .andExpect(status().isForbidden());
        performPost("/api/approvals/" + closedTender.getId() + "/reject", new RejectPayload("RETURNED", "Hijack"), otherBuyer.token())
            .andExpect(status().isForbidden());

        // Owning buyer rejects/returns for re-evaluation
        performPost(
            "/api/approvals/" + closedTender.getId() + "/reject",
            new RejectPayload("RETURNED", "Re-check bidOne references"),
            buyer.token()
        )
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.progressStage").value("EVALUATING"));

        // Re-evaluate bidOne lower, then recommend bidTwo
        performPut(
            "/api/evaluations/" + evalOneId,
            new UpdateEvalPayload("60.00", "70.00", true, "Missing reference certificate"),
            admin.token()
        ).andExpect(status().isOk());

        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), bidTwo.getId(), "WEIGHTED_SCORE", "Now highest ranked"),
            admin.token()
        ).andExpect(status().isCreated());

        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Confirmed"), buyer.token())
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.award.winningBidId").value(bidTwo.getId()));

        // Repeat approval rejected with 409 Conflict
        performPost("/api/approvals/" + closedTender.getId() + "/approve", new ApprovePayload("Repeat"), buyer.token())
            .andExpect(status().isConflict());
    }

    @Test
    void concurrentApprovalRequestsIssueOnlyOneContractAward() throws Exception {
        TestActor buyer = fixtures.registerAndAuthenticateBuyer("buyer.conc@works.test", "Conc Buyer", "Conc Authority");
        TestActor seller = fixtures.registerAndAuthenticateSeller("seller.conc@sup.test", "Conc Seller", "Conc Sup");
        TestActor admin = fixtures.authenticateBootstrapAdmin();

        Tender closedTender = fixtures.createClosedTender(buyer, new BigDecimal("100000.00"));
        Bid bid = fixtures.createBid(closedTender, seller, new BigDecimal("75000.00"), BidStatus.SUBMITTED);

        performPost("/api/evaluations", new EvalPayload(bid.getId(), "90.00", "90.00", true, "Compliant"), admin.token())
            .andExpect(status().isCreated());
        performPost(
            "/api/approvals",
            new RecommendPayload(closedTender.getId(), bid.getId(), "WEIGHTED_SCORE", "Top"),
            admin.token()
        ).andExpect(status().isCreated());
        notificationChannel.clear();

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        try {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(
                            buyer.user().getEmail(),
                            null,
                            List.of(new SimpleGrantedAuthority(SecurityRoles.ROLE_BUYER))
                        )
                    );
                    try {
                        startGate.await();
                        approvalService.approveRecommendation(
                            closedTender.getId(),
                            new ApprovalDtos.ApproveRequest("Concurrent approval")
                        );
                        successes.incrementAndGet();
                    } catch (ApiException | DataIntegrityViolationException ex) {
                        conflicts.incrementAndGet();
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                    return null;
                }));
            }
            startGate.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, successes.get());
        assertEquals(threads - 1, conflicts.get());
        List<ContractAward> awards = contractAwardRepository.findAll();
        assertEquals(1, awards.size());
        assertEquals(1, approvalDecisionRepository.findByTenderIdOrderByDecidedAtDesc(closedTender.getId()).size());
        assertEquals(1L, notificationChannel.messages().stream()
            .filter(msg -> "CONTRACT_AWARDED".equals(msg.eventType()))
            .count());
        assertEquals(1L, auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc("Tender", String.valueOf(closedTender.getId()))
            .stream()
            .filter(log -> "APPROVAL_APPROVED".equals(log.getAction()))
            .count());
    }

    private record EvalPayload(Long bidId, String technicalScore, String financialScore, boolean qualified, String remarks) {}
    private record UpdateEvalPayload(String technicalScore, String financialScore, boolean qualified, String remarks) {}
    private record RecommendPayload(Long tenderId, Long recommendedBidId, String algorithm, String comments) {}
    private record ApprovePayload(String comments) {}
    private record RejectPayload(String decision, String comments) {}
}
