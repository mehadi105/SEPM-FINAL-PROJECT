package com.tenderhaat.unit;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.ApprovalDecision;
import com.tenderhaat.domain.model.AuditLog;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidEvaluation;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.ContractAward;
import com.tenderhaat.domain.model.DecisionType;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.ApprovalDecisionRepository;
import com.tenderhaat.domain.repository.AuditLogRepository;
import com.tenderhaat.domain.repository.BidEvaluationRepository;
import com.tenderhaat.domain.repository.BidRepository;
import com.tenderhaat.domain.repository.ContractAwardRepository;
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.domain.repository.UserRepository;
import com.tenderhaat.dto.ApprovalDtos;
import com.tenderhaat.dto.EvaluationDtos.DerivedEvaluationStage;
import com.tenderhaat.events.ContractAwardedEvent;
import com.tenderhaat.events.RecommendationSubmittedEvent;
import com.tenderhaat.events.TenderDecisionRecordedEvent;
import com.tenderhaat.pattern.ScoringAlgorithm;
import com.tenderhaat.pattern.ScoringStrategyFactory;
import com.tenderhaat.pattern.TenderStateMachine;
import com.tenderhaat.service.ApprovalService;
import com.tenderhaat.service.ProcurementWorkflowSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ApprovalServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T03:00:00Z");

    @Mock
    private TenderRepository tenderRepository;
    @Mock
    private BidRepository bidRepository;
    @Mock
    private BidEvaluationRepository evaluationRepository;
    @Mock
    private ApprovalDecisionRepository approvalDecisionRepository;
    @Mock
    private ContractAwardRepository contractAwardRepository;
    @Mock
    private AuditLogRepository auditLogRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private ApprovalService approvalService;
    private User adminUser;
    private User owningBuyer;
    private User otherBuyer;
    private Tender closedTender;
    private Bid topBid;
    private Bid secondBid;

    @BeforeEach
    void setUp() {
        ProcurementWorkflowSupport support = new ProcurementWorkflowSupport(
            userRepository,
            auditLogRepository,
            new ScoringStrategyFactory()
        );
        approvalService = new ApprovalService(
            tenderRepository,
            bidRepository,
            evaluationRepository,
            approvalDecisionRepository,
            contractAwardRepository,
            auditLogRepository,
            new TenderStateMachine(Clock.fixed(NOW, ZoneOffset.UTC)),
            support,
            eventPublisher,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );

        adminUser = new User("admin@tenderhaat.test", "hash", "Admin", null, true);
        ReflectionTestUtils.setField(adminUser, "id", 1L);
        adminUser.addRole(new Role(SecurityRoles.ADMIN));

        Organization ownerOrg = new Organization("Owner Authority", null, OrgType.BUYER);
        ReflectionTestUtils.setField(ownerOrg, "id", 10L);
        owningBuyer = new User("buyer@owner.test", "hash", "Owner Buyer", ownerOrg, true);
        ReflectionTestUtils.setField(owningBuyer, "id", 2L);
        owningBuyer.addRole(new Role(SecurityRoles.BUYER));

        Organization otherOrg = new Organization("Other Authority", null, OrgType.BUYER);
        ReflectionTestUtils.setField(otherOrg, "id", 11L);
        otherBuyer = new User("buyer@other.test", "hash", "Other Buyer", otherOrg, true);
        ReflectionTestUtils.setField(otherBuyer, "id", 3L);
        otherBuyer.addRole(new Role(SecurityRoles.BUYER));

        closedTender = new Tender(
            "TH-2026-200",
            "City Water SCADA",
            "Telemetry and PLC rollout",
            ownerOrg,
            owningBuyer,
            TenderStatus.CLOSED,
            NOW.minusSeconds(3600),
            new BigDecimal("200000.00")
        );
        ReflectionTestUtils.setField(closedTender, "id", 50L);

        Organization sup1 = new Organization("Alpha Tech", null, OrgType.SUPPLIER);
        ReflectionTestUtils.setField(sup1, "id", 21L);
        topBid = new Bid(closedTender, sup1, owningBuyer, new BigDecimal("150000.00"), "Proposal A", BidStatus.QUALIFIED);
        ReflectionTestUtils.setField(topBid, "id", 100L);

        Organization sup2 = new Organization("Beta Systems", null, OrgType.SUPPLIER);
        ReflectionTestUtils.setField(sup2, "id", 22L);
        secondBid = new Bid(closedTender, sup2, owningBuyer, new BigDecimal("170000.00"), "Proposal B", BidStatus.QUALIFIED);
        ReflectionTestUtils.setField(secondBid, "id", 101L);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void requiresJustificationWhenRecommendingNonTopBidAndPublishesRecommendationEvent() {
        authenticateAs(adminUser, SecurityRoles.ROLE_ADMIN);
        BidEvaluation e1 = new BidEvaluation(topBid, adminUser, new BigDecimal("92.00"), new BigDecimal("88.00"), "Top");
        BidEvaluation e2 = new BidEvaluation(secondBid, adminUser, new BigDecimal("78.00"), new BigDecimal("75.00"), "2nd");

        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(adminUser.getEmail()))
            .thenReturn(Optional.of(adminUser));
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(closedTender));
        when(contractAwardRepository.existsByTenderId(50L)).thenReturn(false);
        when(auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc("Tender", "50")).thenReturn(List.of());
        when(bidRepository.findOpenedBidsByTenderId(50L)).thenReturn(List.of(topBid, secondBid));
        when(evaluationRepository.findByTenderIdWithDetails(50L)).thenReturn(List.of(e1, e2));

        ApiException missingReason = assertThrows(
            ApiException.class,
            () -> approvalService.recommendWinner(
                new ApprovalDtos.RecommendRequest(50L, 101L, ScoringAlgorithm.WEIGHTED_SCORE, null, null, null, "  ")
            )
        );
        assertEquals(HttpStatus.BAD_REQUEST, missingReason.getStatus());
        verifyNoInteractions(eventPublisher);

        when(auditLogRepository.saveAndFlush(any(AuditLog.class))).thenAnswer(inv -> {
            AuditLog log = inv.getArgument(0);
            ReflectionTestUtils.setField(log, "id", 800L);
            return log;
        });

        var recommendation = approvalService.recommendWinner(
            new ApprovalDtos.RecommendRequest(50L, 100L, ScoringAlgorithm.WEIGHTED_SCORE, null, null, null, "Top score")
        );
        assertEquals(100L, recommendation.recommendedBidId());
        verify(eventPublisher).publishEvent(any(RecommendationSubmittedEvent.class));
    }

    @Test
    void onlyOwningBuyerCanApproveAndApprovalEmitsAwardAndEvent() {
        authenticateAs(otherBuyer, SecurityRoles.ROLE_BUYER);
        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(otherBuyer.getEmail()))
            .thenReturn(Optional.of(otherBuyer));
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(closedTender));

        ApiException forbidden = assertThrows(
            ApiException.class,
            () -> approvalService.approveRecommendation(50L, new ApprovalDtos.ApproveRequest("Attempt"))
        );
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatus());

        authenticateAs(owningBuyer, SecurityRoles.ROLE_BUYER);
        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(owningBuyer.getEmail()))
            .thenReturn(Optional.of(owningBuyer));
        when(contractAwardRepository.existsByTenderId(50L)).thenReturn(false);

        AuditLog recLog = new AuditLog(
            adminUser,
            ProcurementWorkflowSupport.ACTION_RECOMMENDATION_SUBMITTED,
            ProcurementWorkflowSupport.ENTITY_TENDER,
            "50",
            "bidId=100;algorithm=WEIGHTED_SCORE;score=90.40;comments=Top bid"
        );
        ReflectionTestUtils.setField(recLog, "id", 800L);
        when(auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc("Tender", "50")).thenReturn(List.of(recLog));
        when(bidRepository.findWithDetailsById(100L)).thenReturn(Optional.of(topBid));
        when(bidRepository.findOpenedBidsByTenderId(50L)).thenReturn(List.of(topBid, secondBid));
        when(approvalDecisionRepository.saveAndFlush(any(ApprovalDecision.class))).thenAnswer(inv -> {
            ApprovalDecision d = inv.getArgument(0);
            ReflectionTestUtils.setField(d, "id", 900L);
            return d;
        });
        when(contractAwardRepository.saveAndFlush(any(ContractAward.class))).thenAnswer(inv -> {
            ContractAward a = inv.getArgument(0);
            ReflectionTestUtils.setField(a, "id", 950L);
            return a;
        });

        var outcome = approvalService.approveRecommendation(50L, new ApprovalDtos.ApproveRequest("Approved"));
        assertEquals(TenderStatus.AWARDED, outcome.tenderStatus());
        assertEquals(DerivedEvaluationStage.AWARDED, outcome.progressStage());
        assertNotNull(outcome.award());
        assertEquals(950L, outcome.award().id());
        assertEquals(BidStatus.AWARDED, topBid.getStatus());
        assertEquals(BidStatus.REJECTED, secondBid.getStatus());
        verify(eventPublisher).publishEvent(any(TenderDecisionRecordedEvent.class));
        verify(eventPublisher).publishEvent(any(ContractAwardedEvent.class));
    }

    @Test
    void buyerRejectionReturnsTenderToEvaluatingAndRejectsDuplicateAward() {
        authenticateAs(owningBuyer, SecurityRoles.ROLE_BUYER);
        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(owningBuyer.getEmail()))
            .thenReturn(Optional.of(owningBuyer));
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(closedTender));
        when(contractAwardRepository.existsByTenderId(50L)).thenReturn(false);

        AuditLog recLog = new AuditLog(
            adminUser,
            ProcurementWorkflowSupport.ACTION_RECOMMENDATION_SUBMITTED,
            ProcurementWorkflowSupport.ENTITY_TENDER,
            "50",
            "bidId=100;algorithm=WEIGHTED_SCORE;score=90.40;comments=Top bid"
        );
        ReflectionTestUtils.setField(recLog, "id", 800L);
        when(auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc("Tender", "50")).thenReturn(List.of(recLog));
        when(approvalDecisionRepository.saveAndFlush(any(ApprovalDecision.class))).thenAnswer(inv -> {
            ApprovalDecision d = inv.getArgument(0);
            ReflectionTestUtils.setField(d, "id", 901L);
            return d;
        });

        var rejected = approvalService.rejectRecommendation(
            50L,
            new ApprovalDtos.RejectRequest(DecisionType.RETURNED, "Verify compliance warranty")
        );
        assertEquals(TenderStatus.CLOSED, rejected.tenderStatus());
        assertEquals(DerivedEvaluationStage.EVALUATING, rejected.progressStage());
        assertNull(rejected.award());
        verify(eventPublisher).publishEvent(any(TenderDecisionRecordedEvent.class));

        when(contractAwardRepository.existsByTenderId(50L)).thenReturn(true);
        ApiException dupAward = assertThrows(
            ApiException.class,
            () -> approvalService.approveRecommendation(50L, new ApprovalDtos.ApproveRequest("Second attempt"))
        );
        assertEquals(HttpStatus.CONFLICT, dupAward.getStatus());
    }

    private void authenticateAs(User user, String authority) {
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(
                user.getEmail(),
                null,
                List.of(new SimpleGrantedAuthority(authority))
            )
        );
    }
}
