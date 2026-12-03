package com.tenderhaat.integration;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.domain.model.ApprovalDecision;
import com.tenderhaat.domain.model.AuditLog;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidEvaluation;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.ContractAward;
import com.tenderhaat.domain.model.DecisionType;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.RevokedToken;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.ApprovalDecisionRepository;
import com.tenderhaat.domain.repository.AuditLogRepository;
import com.tenderhaat.domain.repository.BidEvaluationRepository;
import com.tenderhaat.domain.repository.BidRepository;
import com.tenderhaat.domain.repository.ContractAwardRepository;
import com.tenderhaat.domain.repository.OrganizationRepository;
import com.tenderhaat.domain.repository.RevokedTokenRepository;
import com.tenderhaat.domain.repository.RoleRepository;
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.domain.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class DatabaseMigrationAndRepositoryIT {

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private TenderRepository tenderRepository;

    @Autowired
    private BidRepository bidRepository;

    @Autowired
    private BidEvaluationRepository bidEvaluationRepository;

    @Autowired
    private ApprovalDecisionRepository approvalDecisionRepository;

    @Autowired
    private ContractAwardRepository contractAwardRepository;

    @Autowired
    private RevokedTokenRepository revokedTokenRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    void flywayMigrationsSeedCanonicalRolesAndValidateSchema() {
        assertTrue(roleRepository.findByName(SecurityRoles.ADMIN).isPresent());
        assertTrue(roleRepository.findByName(SecurityRoles.BUYER).isPresent());
        assertTrue(roleRepository.findByName(SecurityRoles.SELLER).isPresent());
    }

    @Test
    void savesUserWithManyToManyRolesAndOrganization() {
        Organization org = organizationRepository.saveAndFlush(
            new Organization("Acme Procurement Corp", "REG-BUY-1001", OrgType.BUYER)
        );
        Role buyerRole = roleRepository.findByName(SecurityRoles.BUYER).orElseThrow();

        User buyer = new User("buyer@acme.test", "$2a$12$hashedpasswordplaceholder", "Jane Buyer", org, true);
        buyer.addRole(buyerRole);
        User saved = userRepository.saveAndFlush(buyer);

        assertNotNull(saved.getId());
        User loaded = userRepository.findWithRolesAndOrganizationByEmailIgnoreCase("BUYER@ACME.TEST").orElseThrow();
        assertEquals("Acme Procurement Corp", loaded.getOrganization().getName());
        assertEquals(1, loaded.getRoles().size());
        assertTrue(loaded.getRoles().stream().anyMatch(r -> SecurityRoles.BUYER.equals(r.getName())));
    }

    @Test
    void duplicateUserEmailThrowsDataIntegrityViolation() {
        userRepository.saveAndFlush(
            new User("unique@tenderhaat.test", "$2a$12$hash1", "First User", null, true)
        );

        assertThrows(
            DataIntegrityViolationException.class,
            () -> userRepository.saveAndFlush(
                new User("unique@tenderhaat.test", "$2a$12$hash2", "Second User", null, true)
            )
        );
    }

    @Test
    void duplicateBidFromSameSupplierOnSameTenderThrowsDataIntegrityViolation() {
        Organization buyerOrg = organizationRepository.saveAndFlush(
            new Organization("Ministry of Works", "REG-BUY-2001", OrgType.BUYER)
        );
        Organization supplierOrg = organizationRepository.saveAndFlush(
            new Organization("Delta Builders Ltd", "REG-SUP-2002", OrgType.SUPPLIER)
        );

        User buyer = userRepository.saveAndFlush(
            new User("procure@ministry.test", "$2a$12$hash", "Buyer Admin", buyerOrg, true)
        );
        User supplierUser = userRepository.saveAndFlush(
            new User("bidder@delta.test", "$2a$12$hash", "Supplier Rep", supplierOrg, true)
        );

        Tender tender = tenderRepository.saveAndFlush(new Tender(
            "TND-2026-001",
            "Campus Fiber Backbone",
            "Install redundant 10G campus fiber.",
            buyerOrg,
            buyer,
            TenderStatus.PUBLISHED,
            Instant.now().plus(7, ChronoUnit.DAYS),
            new BigDecimal("150000.00")
        ));

        bidRepository.saveAndFlush(new Bid(
            tender,
            supplierOrg,
            supplierUser,
            new BigDecimal("142500.00"),
            "Phase 1 trenching and multimode termination plan.",
            BidStatus.SUBMITTED
        ));

        // While tender is PUBLISHED, opened-bid query returns nothing
        assertTrue(bidRepository.findOpenedBidsByTenderId(tender.getId()).isEmpty());
        // Supplier can still view their own scoped bid
        assertTrue(bidRepository.findByTenderIdAndSupplierOrgId(tender.getId(), supplierOrg.getId()).isPresent());

        assertThrows(
            DataIntegrityViolationException.class,
            () -> bidRepository.saveAndFlush(new Bid(
                tender,
                supplierOrg,
                supplierUser,
                new BigDecimal("140000.00"),
                "Duplicate attempt from same supplier org.",
                BidStatus.SUBMITTED
            ))
        );
    }

    @Test
    void fullTenderBidEvaluationApprovalAndAwardLifecyclePersistsCleanly() {
        Organization buyerOrg = organizationRepository.saveAndFlush(
            new Organization("City Transit Authority", "REG-BUY-3001", OrgType.BUYER)
        );
        Organization supplierOrg = organizationRepository.saveAndFlush(
            new Organization("Metro Systems Inc", "REG-SUP-3002", OrgType.SUPPLIER)
        );

        User buyer = userRepository.saveAndFlush(
            new User("lead@transit.test", "$2a$12$hash", "Transit Buyer", buyerOrg, true)
        );
        User supplier = userRepository.saveAndFlush(
            new User("sales@metro.test", "$2a$12$hash", "Metro Seller", supplierOrg, true)
        );
        User evaluator = userRepository.saveAndFlush(
            new User("committee@tenderhaat.test", "$2a$12$hash", "Committee Evaluator", null, true)
        );

        Tender tender = tenderRepository.saveAndFlush(new Tender(
            "TND-2026-002",
            "Automated Ticketing Gates",
            "Supply and commission 40 smart fare gates.",
            buyerOrg,
            buyer,
            TenderStatus.CLOSED,
            Instant.now().minus(1, ChronoUnit.DAYS),
            new BigDecimal("500000.00")
        ));

        Bid winningBid = bidRepository.saveAndFlush(new Bid(
            tender,
            supplierOrg,
            supplier,
            new BigDecimal("475000.00"),
            "ISO-compliant optical turnstiles with 5-year SLA.",
            BidStatus.QUALIFIED
        ));

        List<Bid> openedBids = bidRepository.findOpenedBidsByTenderId(tender.getId());
        assertEquals(1, openedBids.size());
        assertEquals(new BigDecimal("475000.00"), openedBids.getFirst().getAmount());

        BidEvaluation evaluation = bidEvaluationRepository.saveAndFlush(new BidEvaluation(
            winningBid,
            evaluator,
            new BigDecimal("88.50"),
            new BigDecimal("92.00"),
            "Exceeds technical throughput requirements."
        ));
        assertNotNull(evaluation.getId());
        assertTrue(bidEvaluationRepository.existsByBidIdAndEvaluatorId(winningBid.getId(), evaluator.getId()));

        ApprovalDecision approval = approvalDecisionRepository.saveAndFlush(new ApprovalDecision(
            tender,
            buyer,
            DecisionType.APPROVED,
            "Budget and evaluation score verified."
        ));
        assertNotNull(approval.getId());

        tender.setStatus(TenderStatus.AWARDED);
        winningBid.setStatus(BidStatus.AWARDED);
        tenderRepository.saveAndFlush(tender);
        bidRepository.saveAndFlush(winningBid);

        ContractAward award = contractAwardRepository.saveAndFlush(new ContractAward(
            tender,
            winningBid,
            buyer,
            winningBid.getAmount()
        ));
        assertNotNull(award.getId());
        assertEquals(
            award.getId(),
            contractAwardRepository.findByTenderId(tender.getId()).orElseThrow().getId()
        );
    }

    @Test
    void persistsRevokedTokensAndAuditLogs() {
        User actor = userRepository.saveAndFlush(
            new User("audit.actor@tenderhaat.test", "$2a$12$hash", "Audit Actor", null, true)
        );
        String jti = UUID.randomUUID().toString();
        Instant expiresAt = Instant.now().plus(2, ChronoUnit.HOURS);

        revokedTokenRepository.saveAndFlush(new RevokedToken(jti, actor, expiresAt));
        assertTrue(revokedTokenRepository.existsByTokenJti(jti));
        assertFalse(revokedTokenRepository.existsByTokenJti("non-existent-jti"));

        AuditLog log = auditLogRepository.saveAndFlush(new AuditLog(
            actor,
            "TOKEN_REVOKED",
            "REVOKED_TOKEN",
            jti,
            "User logged out explicitly."
        ));
        assertNotNull(log.getId());
        assertEquals(
            1,
            auditLogRepository.findByEntityTypeAndEntityIdOrderByCreatedAtDesc("REVOKED_TOKEN", jti).size()
        );
    }
}
