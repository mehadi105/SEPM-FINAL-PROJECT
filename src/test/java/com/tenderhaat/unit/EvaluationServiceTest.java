package com.tenderhaat.unit;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.AuditLog;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidEvaluation;
import com.tenderhaat.domain.model.BidStatus;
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
import com.tenderhaat.dto.EvaluationDtos;
import com.tenderhaat.pattern.ScoringAlgorithm;
import com.tenderhaat.pattern.ScoringStrategyFactory;
import com.tenderhaat.service.EvaluationService;
import com.tenderhaat.service.ProcurementWorkflowSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EvaluationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T03:00:00Z");

    @Mock
    private BidEvaluationRepository evaluationRepository;
    @Mock
    private BidRepository bidRepository;
    @Mock
    private TenderRepository tenderRepository;
    @Mock
    private ApprovalDecisionRepository approvalDecisionRepository;
    @Mock
    private ContractAwardRepository contractAwardRepository;
    @Mock
    private AuditLogRepository auditLogRepository;
    @Mock
    private UserRepository userRepository;

    private EvaluationService evaluationService;
    private User adminUser;
    private Organization buyerOrg;
    private Tender closedTender;

    @BeforeEach
    void setUp() {
        ProcurementWorkflowSupport support = new ProcurementWorkflowSupport(
            userRepository,
            auditLogRepository,
            new ScoringStrategyFactory()
        );
        evaluationService = new EvaluationService(
            evaluationRepository,
            bidRepository,
            tenderRepository,
            approvalDecisionRepository,
            contractAwardRepository,
            auditLogRepository,
            support,
            Clock.fixed(NOW, ZoneOffset.UTC)
        );

        adminUser = new User("admin@tenderhaat.test", "hash", "Committee Admin", null, true);
        ReflectionTestUtils.setField(adminUser, "id", 1L);
        adminUser.addRole(new Role(SecurityRoles.ADMIN));

        buyerOrg = new Organization("Public Works", null, OrgType.BUYER);
        ReflectionTestUtils.setField(buyerOrg, "id", 10L);

        User buyerUser = new User("buyer@works.test", "hash", "Buyer User", buyerOrg, true);
        ReflectionTestUtils.setField(buyerUser, "id", 2L);

        closedTender = new Tender(
            "TH-2026-100",
            "Grid Modernization",
            "Upgrade switches",
            buyerOrg,
            buyerUser,
            TenderStatus.CLOSED,
            NOW.minusSeconds(3600),
            new BigDecimal("100000.00")
        );
        ReflectionTestUtils.setField(closedTender, "id", 50L);

        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(
                adminUser.getEmail(),
                null,
                List.of(new SimpleGrantedAuthority(SecurityRoles.ROLE_ADMIN))
            )
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsEvaluationBeforeTenderClosure() {
        closedTender.setStatus(TenderStatus.PUBLISHED);
        Bid bid = makeBid(100L, "Alpha Ltd", "80000.00", BidStatus.SUBMITTED);

        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(adminUser.getEmail()))
            .thenReturn(Optional.of(adminUser));
        when(bidRepository.findWithDetailsById(100L)).thenReturn(Optional.of(bid));
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(closedTender));

        ApiException ex = assertThrows(
            ApiException.class,
            () -> evaluationService.createEvaluation(
                new EvaluationDtos.CreateEvaluationRequest(100L, new BigDecimal("85"), new BigDecimal("80"), true, "OK")
            )
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
    }

    @Test
    void rejectsDuplicateEvaluationAndWithdrawnBid() {
        Bid activeBid = makeBid(100L, "Alpha Ltd", "80000.00", BidStatus.SUBMITTED);
        Bid withdrawnBid = makeBid(101L, "Beta Ltd", "70000.00", BidStatus.WITHDRAWN);

        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(adminUser.getEmail()))
            .thenReturn(Optional.of(adminUser));
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(closedTender));
        when(auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc("Tender", "50")).thenReturn(List.of());
        when(contractAwardRepository.existsByTenderId(50L)).thenReturn(false);

        when(bidRepository.findWithDetailsById(101L)).thenReturn(Optional.of(withdrawnBid));
        ApiException withdrawnEx = assertThrows(
            ApiException.class,
            () -> evaluationService.createEvaluation(
                new EvaluationDtos.CreateEvaluationRequest(101L, new BigDecimal("80"), new BigDecimal("80"), true, "No")
            )
        );
        assertEquals(HttpStatus.CONFLICT, withdrawnEx.getStatus());

        when(bidRepository.findWithDetailsById(100L)).thenReturn(Optional.of(activeBid));
        when(evaluationRepository.existsByBidIdAndEvaluatorId(100L, 1L)).thenReturn(true);
        ApiException dupEx = assertThrows(
            ApiException.class,
            () -> evaluationService.createEvaluation(
                new EvaluationDtos.CreateEvaluationRequest(100L, new BigDecimal("80"), new BigDecimal("80"), true, "Dup")
            )
        );
        assertEquals(HttpStatus.CONFLICT, dupEx.getStatus());
    }

    @Test
    void createsUpdatesAndDeletesEvaluationWithAuditTrail() {
        Bid bid = makeBid(100L, "Alpha Ltd", "80000.00", BidStatus.SUBMITTED);

        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(adminUser.getEmail()))
            .thenReturn(Optional.of(adminUser));
        when(bidRepository.findWithDetailsById(100L)).thenReturn(Optional.of(bid));
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(closedTender));
        when(auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc("Tender", "50")).thenReturn(List.of());
        when(contractAwardRepository.existsByTenderId(50L)).thenReturn(false);
        when(evaluationRepository.existsByBidIdAndEvaluatorId(100L, 1L)).thenReturn(false);
        when(evaluationRepository.saveAndFlush(any(BidEvaluation.class))).thenAnswer(inv -> {
            BidEvaluation e = inv.getArgument(0);
            if (e.getId() == null) {
                ReflectionTestUtils.setField(e, "id", 500L);
            }
            return e;
        });

        var created = evaluationService.createEvaluation(
            new EvaluationDtos.CreateEvaluationRequest(100L, new BigDecimal("82.50"), new BigDecimal("78.00"), true, "Solid")
        );
        assertEquals(500L, created.id());
        assertEquals(BidStatus.QUALIFIED, created.bidStatus());

        BidEvaluation persisted = new BidEvaluation(bid, adminUser, new BigDecimal("82.50"), new BigDecimal("78.00"), "Solid");
        ReflectionTestUtils.setField(persisted, "id", 500L);
        when(evaluationRepository.findWithDetailsById(500L)).thenReturn(Optional.of(persisted));

        var updated = evaluationService.updateEvaluation(
            500L,
            new EvaluationDtos.UpdateEvaluationRequest(new BigDecimal("90.00"), new BigDecimal("85.00"), true, "Revised")
        );
        assertEquals(new BigDecimal("90.00"), updated.technicalScore());
        verify(auditLogRepository).save(argThat((AuditLog log) -> "EVALUATION_UPDATED".equals(log.getAction())));

        when(evaluationRepository.findByBidId(100L)).thenReturn(List.of());
        evaluationService.deleteEvaluation(500L);
        assertEquals(BidStatus.SUBMITTED, bid.getStatus());
        verify(auditLogRepository).save(argThat((AuditLog log) -> "EVALUATION_DELETED".equals(log.getAction())));
    }

    @Test
    void ranksCompliantBidsDeterministicallyWithTieBreaking() {
        Bid higherPrice = makeBid(100L, "Alpha Ltd", "90000.00", BidStatus.QUALIFIED);
        Bid lowerPrice = makeBid(101L, "Beta Ltd", "80000.00", BidStatus.QUALIFIED);
        BidEvalPair p1 = new BidEvalPair(higherPrice, "80.00", "80.00");
        BidEvalPair p2 = new BidEvalPair(lowerPrice, "80.00", "80.00");

        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(adminUser.getEmail()))
            .thenReturn(Optional.of(adminUser));
        when(tenderRepository.findWithDetailsById(50L)).thenReturn(Optional.of(closedTender));
        when(bidRepository.findOpenedBidsByTenderId(50L)).thenReturn(List.of(higherPrice, lowerPrice));
        when(evaluationRepository.findByTenderIdWithDetails(50L)).thenReturn(List.of(p1.eval(), p2.eval()));
        when(auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc("Tender", "50")).thenReturn(List.of());
        when(approvalDecisionRepository.findByTenderIdOrderByDecidedAtDesc(50L)).thenReturn(List.of());

        var ranking = evaluationService.rankTenderBids(50L, ScoringAlgorithm.WEIGHTED_SCORE, null, null, null);
        assertEquals(EvaluationDtos.DerivedEvaluationStage.EVALUATING, ranking.progressStage());
        assertEquals(2, ranking.rankings().size());
        // Tied at 80.00 -> lower bid amount wins rank 1
        assertEquals(101L, ranking.rankings().get(0).bidId());
        assertEquals(100L, ranking.rankings().get(1).bidId());
    }

    private Bid makeBid(Long id, String orgName, String amount, BidStatus status) {
        Organization sup = new Organization(orgName, null, OrgType.SUPPLIER);
        ReflectionTestUtils.setField(sup, "id", id + 1000);
        User rep = new User(orgName.toLowerCase().replace(" ", "") + "@sup.test", "h", orgName, sup, true);
        Bid bid = new Bid(closedTender, sup, rep, new BigDecimal(amount), "Proposal", status);
        ReflectionTestUtils.setField(bid, "id", id);
        return bid;
    }

    private class BidEvalPair {
        private final BidEvaluation eval;

        BidEvalPair(Bid bid, String tech, String fin) {
            this.eval = new BidEvaluation(bid, adminUser, new BigDecimal(tech), new BigDecimal(fin), "Evaluated");
            ReflectionTestUtils.setField(this.eval, "id", bid.getId() + 5000);
        }

        BidEvaluation eval() {
            return eval;
        }
    }
}
