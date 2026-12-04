package com.tenderhaat.integration.fixture;

import com.tenderhaat.auth.AuthService;
import com.tenderhaat.auth.JwtService;
import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.Organization;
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
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.domain.repository.UserRepository;
import com.tenderhaat.dto.AuthDtos;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * Reusable PostgreSQL-backed fixtures for controller integration tests.
 */
@Component
public class IntegrationTestFixtures {

    public static final String BOOTSTRAP_ADMIN_EMAIL = "bootstrap.admin@tenderhaat.test";
    public static final String BOOTSTRAP_ADMIN_PASSWORD = "BootstrapAdmin#2026";
    public static final String DEFAULT_PASSWORD = "StrongPassword#2026";

    private final AuthService authService;
    private final JwtService jwtService;
    private final Clock clock;
    private final AuditLogRepository auditLogRepository;
    private final ContractAwardRepository contractAwardRepository;
    private final ApprovalDecisionRepository approvalDecisionRepository;
    private final BidEvaluationRepository bidEvaluationRepository;
    private final BidRepository bidRepository;
    private final TenderRepository tenderRepository;
    private final RevokedTokenRepository revokedTokenRepository;
    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;

    public IntegrationTestFixtures(
        AuthService authService,
        JwtService jwtService,
        Clock clock,
        AuditLogRepository auditLogRepository,
        ContractAwardRepository contractAwardRepository,
        ApprovalDecisionRepository approvalDecisionRepository,
        BidEvaluationRepository bidEvaluationRepository,
        BidRepository bidRepository,
        TenderRepository tenderRepository,
        RevokedTokenRepository revokedTokenRepository,
        UserRepository userRepository,
        OrganizationRepository organizationRepository
    ) {
        this.authService = authService;
        this.jwtService = jwtService;
        this.clock = clock;
        this.auditLogRepository = auditLogRepository;
        this.contractAwardRepository = contractAwardRepository;
        this.approvalDecisionRepository = approvalDecisionRepository;
        this.bidEvaluationRepository = bidEvaluationRepository;
        this.bidRepository = bidRepository;
        this.tenderRepository = tenderRepository;
        this.revokedTokenRepository = revokedTokenRepository;
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
    }

    public record TestActor(User user, Organization organization, String token) {}

    /**
     * Clears test domain rows in foreign-key-safe order while preserving Flyway-seeded roles
     * and the bootstrapped ADMIN account.
     */
    @Transactional
    public void resetDatabase() {
        auditLogRepository.deleteAllInBatch();
        contractAwardRepository.deleteAllInBatch();
        approvalDecisionRepository.deleteAllInBatch();
        bidEvaluationRepository.deleteAllInBatch();
        bidRepository.deleteAllInBatch();
        tenderRepository.deleteAllInBatch();
        revokedTokenRepository.deleteAllInBatch();

        userRepository.findAll().stream()
            .filter(user -> !BOOTSTRAP_ADMIN_EMAIL.equalsIgnoreCase(user.getEmail()))
            .forEach(userRepository::delete);
        userRepository.flush();

        organizationRepository.deleteAllInBatch();
    }

    public TestActor registerAndAuthenticateBuyer(String email, String fullName, String orgName) {
        return registerAndAuthenticate(email, fullName, SecurityRoles.BUYER, orgName);
    }

    public TestActor registerAndAuthenticateSeller(String email, String fullName, String orgName) {
        return registerAndAuthenticate(email, fullName, SecurityRoles.SELLER, orgName);
    }

    public TestActor authenticateBootstrapAdmin() {
        AuthDtos.TokenResponse login = authService.login(
            new AuthDtos.LoginRequest(BOOTSTRAP_ADMIN_EMAIL, BOOTSTRAP_ADMIN_PASSWORD)
        );
        User admin = userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(BOOTSTRAP_ADMIN_EMAIL)
            .orElseThrow();
        return new TestActor(admin, admin.getOrganization(), login.token());
    }

    public String issueToken(String email, String role, Long userId) {
        return jwtService.issue(email, role, userId);
    }

    public Tender createOpenPublishedTender(TestActor buyer, BigDecimal budget) {
        return createTender(
            buyer,
            null,
            "Open Procurement Tender",
            TenderStatus.PUBLISHED,
            clock.instant().plus(7, ChronoUnit.DAYS),
            budget
        );
    }

    public Tender createExpiredPublishedTender(TestActor buyer, BigDecimal budget) {
        return createTender(
            buyer,
            null,
            "Expired Published Tender",
            TenderStatus.PUBLISHED,
            clock.instant().minus(1, ChronoUnit.HOURS),
            budget
        );
    }

    public Tender createClosedTender(TestActor buyer, BigDecimal budget) {
        return createTender(
            buyer,
            null,
            "Closed Tender For Evaluation",
            TenderStatus.CLOSED,
            clock.instant().minus(1, ChronoUnit.HOURS),
            budget
        );
    }

    public Tender createTender(
        TestActor buyer,
        String tenderCode,
        String title,
        TenderStatus status,
        Instant deadline,
        BigDecimal budget
    ) {
        String resolvedCode = (tenderCode == null || tenderCode.isBlank())
            ? "TH-IT-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase()
            : tenderCode;
        Tender tender = new Tender(
            resolvedCode,
            title,
            "Detailed procurement specification for " + title,
            buyer.organization(),
            buyer.user(),
            status,
            deadline,
            budget
        );
        return tenderRepository.saveAndFlush(tender);
    }

    public Bid createBid(Tender tender, TestActor seller, BigDecimal amount, BidStatus status) {
        Bid bid = new Bid(
            tender,
            seller.organization(),
            seller.user(),
            amount,
            "Compliant technical proposal and delivery schedule from " + seller.organization().getName(),
            status
        );
        return bidRepository.saveAndFlush(bid);
    }

    private TestActor registerAndAuthenticate(String email, String fullName, String role, String orgName) {
        authService.register(new AuthDtos.RegisterRequest(fullName, email, DEFAULT_PASSWORD, role, orgName));
        AuthDtos.TokenResponse login = authService.login(new AuthDtos.LoginRequest(email, DEFAULT_PASSWORD));
        User persisted = userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(login.user().email())
            .orElseThrow();
        return new TestActor(persisted, persisted.getOrganization(), login.token());
    }
}
