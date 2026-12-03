package com.tenderhaat.unit;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.AuditLog;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.AuditLogRepository;
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.domain.repository.UserRepository;
import com.tenderhaat.dto.TenderDtos;
import com.tenderhaat.pattern.TenderStateMachine;
import com.tenderhaat.service.TenderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TenderServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-04T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock
    private TenderRepository tenderRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuditLogRepository auditLogRepository;

    private TenderService tenderService;
    private Organization buyerOrg;
    private Organization otherBuyerOrg;
    private Organization sellerOrg;
    private User buyerUser;
    private User otherBuyerUser;
    private User sellerUser;
    private User adminUser;

    @BeforeEach
    void setUp() {
        tenderService = new TenderService(
            tenderRepository,
            userRepository,
            auditLogRepository,
            new TenderStateMachine(FIXED_CLOCK),
            FIXED_CLOCK
        );

        buyerOrg = orgWithId(10L, "KUET Central Store", OrgType.BUYER);
        otherBuyerOrg = orgWithId(20L, "Other Ministry", OrgType.BUYER);
        sellerOrg = orgWithId(30L, "Padma Tech Ltd", OrgType.SUPPLIER);

        buyerUser = userWithId(100L, "buyer@kuet.test", "Buyer One", buyerOrg, SecurityRoles.BUYER);
        otherBuyerUser = userWithId(101L, "other@ministry.test", "Buyer Two", otherBuyerOrg, SecurityRoles.BUYER);
        sellerUser = userWithId(102L, "seller@padma.test", "Seller Rep", sellerOrg, SecurityRoles.SELLER);
        adminUser = userWithId(103L, "admin@tenderhaat.test", "Admin Evaluator", null, SecurityRoles.ADMIN);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void buyerCreatesDraftAndRecordsAuditLog() {
        authenticateAs(buyerUser, SecurityRoles.BUYER);
        when(tenderRepository.existsByTenderCodeIgnoreCase("TH-LAB-01")).thenReturn(false);
        when(tenderRepository.saveAndFlush(any(Tender.class))).thenAnswer(inv -> {
            Tender saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 501L);
            return saved;
        });

        var request = new TenderDtos.CreateTenderRequest(
            " th-lab-01 ",
            "Network Switches",
            "Supply 12 managed gigabit switches with 3-year support",
            NOW.plusSeconds(7200),
            new BigDecimal("25000.00")
        );

        TenderDtos.TenderDetailResponse response = tenderService.createDraft(request);

        assertEquals(501L, response.id());
        assertEquals("TH-LAB-01", response.tenderCode());
        assertEquals(TenderStatus.DRAFT, response.status());
        assertEquals(10L, response.buyerOrgId());
        assertFalse(response.biddingOpen());
        verify(auditLogRepository).save(any(AuditLog.class));
    }

    @Test
    void createDraftRejectsInvalidDeadlineBudgetDuplicateCodeAndNonBuyer() {
        authenticateAs(buyerUser, SecurityRoles.BUYER);

        var pastDeadline = new TenderDtos.CreateTenderRequest(
            null,
            "Desktop PCs",
            "Supply desktop systems for teaching lab",
            NOW.minusSeconds(10),
            new BigDecimal("10000.00")
        );
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () -> tenderService.createDraft(pastDeadline)).getStatus());

        var zeroBudget = new TenderDtos.CreateTenderRequest(
            null,
            "Desktop PCs",
            "Supply desktop systems for teaching lab",
            NOW.plusSeconds(3600),
            BigDecimal.ZERO
        );
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () -> tenderService.createDraft(zeroBudget)).getStatus());

        when(tenderRepository.existsByTenderCodeIgnoreCase("DUP-01")).thenReturn(true);
        var dupCode = new TenderDtos.CreateTenderRequest(
            "DUP-01",
            "Desktop PCs",
            "Supply desktop systems for teaching lab",
            NOW.plusSeconds(3600),
            new BigDecimal("10000.00")
        );
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> tenderService.createDraft(dupCode)).getStatus());

        authenticateAs(sellerUser, SecurityRoles.SELLER);
        var validReq = new TenderDtos.CreateTenderRequest(
            null,
            "Desktop PCs",
            "Supply desktop systems for teaching lab",
            NOW.plusSeconds(3600),
            new BigDecimal("10000.00")
        );
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> tenderService.createDraft(validReq)).getStatus());
    }

    @Test
    void buyerListsOwnTendersAndPublicBrowseValidatesBudgetBounds() {
        authenticateAs(buyerUser, SecurityRoles.BUYER);
        Tender ownDraft = tenderWithId(1L, buyerOrg, buyerUser, TenderStatus.DRAFT, NOW.plusSeconds(3600));
        when(tenderRepository.findAll(any(Specification.class), any(Sort.class))).thenReturn(List.of(ownDraft));

        List<TenderDtos.TenderSummaryResponse> mine = tenderService.listOwnTenders(null, null);
        assertEquals(1, mine.size());
        assertEquals(TenderStatus.DRAFT, mine.getFirst().status());

        SecurityContextHolder.clearContext();
        ApiException invalidBounds = assertThrows(
            ApiException.class,
            () -> tenderService.browsePublicTenders(null, null, new BigDecimal("5000"), new BigDecimal("1000"), false)
        );
        assertEquals(HttpStatus.BAD_REQUEST, invalidBounds.getStatus());
    }

    @Test
    void enforcesVisibilityForDraftCancelledAndPublicTenders() {
        Tender draft = tenderWithId(11L, buyerOrg, buyerUser, TenderStatus.DRAFT, NOW.plusSeconds(3600));
        when(tenderRepository.findWithDetailsById(11L)).thenReturn(Optional.of(draft));

        // Anonymous, seller, other buyer, and admin cannot read private buyer draft
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> tenderService.getTenderDetail(11L)).getStatus());

        authenticateAs(sellerUser, SecurityRoles.SELLER);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> tenderService.getTenderDetail(11L)).getStatus());

        authenticateAs(otherBuyerUser, SecurityRoles.BUYER);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> tenderService.getTenderDetail(11L)).getStatus());

        authenticateAs(buyerUser, SecurityRoles.BUYER);
        assertEquals(11L, tenderService.getTenderDetail(11L).id());

        // Cancelled tender visible to owning buyer and admin, hidden from public/seller/other buyer
        Tender cancelled = tenderWithId(12L, buyerOrg, buyerUser, TenderStatus.CANCELLED, NOW.plusSeconds(3600));
        when(tenderRepository.findWithDetailsById(12L)).thenReturn(Optional.of(cancelled));

        SecurityContextHolder.clearContext();
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> tenderService.getTenderDetail(12L)).getStatus());

        authenticateAs(adminUser, SecurityRoles.ADMIN);
        assertEquals(12L, tenderService.getTenderDetail(12L).id());

        // Published tender visible to public
        Tender published = tenderWithId(13L, buyerOrg, buyerUser, TenderStatus.PUBLISHED, NOW.plusSeconds(3600));
        when(tenderRepository.findWithDetailsById(13L)).thenReturn(Optional.of(published));
        SecurityContextHolder.clearContext();
        TenderDtos.TenderDetailResponse pubDetail = tenderService.getTenderDetail(13L);
        assertTrue(pubDetail.biddingOpen());
    }

    @Test
    void editAndDeleteAllowOnlyOwningBuyerOnDraft() {
        Tender draft = tenderWithId(20L, buyerOrg, buyerUser, TenderStatus.DRAFT, NOW.plusSeconds(3600));
        when(tenderRepository.findLockedById(20L)).thenReturn(Optional.of(draft));

        var updateReq = new TenderDtos.UpdateTenderRequest(
            "Updated Title",
            "Updated detailed technical specification text",
            NOW.plusSeconds(7200),
            new BigDecimal("30000.00")
        );

        authenticateAs(otherBuyerUser, SecurityRoles.BUYER);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> tenderService.updateDraft(20L, updateReq)).getStatus());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> tenderService.deleteDraft(20L)).getStatus());

        authenticateAs(buyerUser, SecurityRoles.BUYER);
        when(tenderRepository.saveAndFlush(draft)).thenReturn(draft);
        TenderDtos.TenderDetailResponse updated = tenderService.updateDraft(20L, updateReq);
        assertEquals("Updated Title", updated.title());

        tenderService.deleteDraft(20L);
        verify(tenderRepository).delete(draft);

        Tender published = tenderWithId(21L, buyerOrg, buyerUser, TenderStatus.PUBLISHED, NOW.plusSeconds(3600));
        when(tenderRepository.findLockedById(21L)).thenReturn(Optional.of(published));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> tenderService.updateDraft(21L, updateReq)).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> tenderService.deleteDraft(21L)).getStatus());
        verify(tenderRepository, never()).delete(published);
    }

    @Test
    void publishCloseAndCancelEnforceOwnershipDeadlinesAndTransitions() {
        Tender draft = tenderWithId(30L, buyerOrg, buyerUser, TenderStatus.DRAFT, NOW.plusSeconds(3600));
        when(tenderRepository.findLockedById(30L)).thenReturn(Optional.of(draft));
        when(tenderRepository.saveAndFlush(draft)).thenReturn(draft);

        authenticateAs(otherBuyerUser, SecurityRoles.BUYER);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> tenderService.publish(30L)).getStatus());

        authenticateAs(buyerUser, SecurityRoles.BUYER);
        assertEquals(TenderStatus.PUBLISHED, tenderService.publish(30L).status());

        // Premature close rejected
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> tenderService.close(30L)).getStatus());

        // Close succeeds once deadline reached
        Tender expired = tenderWithId(31L, buyerOrg, buyerUser, TenderStatus.PUBLISHED, NOW.minusSeconds(30));
        when(tenderRepository.findLockedById(31L)).thenReturn(Optional.of(expired));
        when(tenderRepository.saveAndFlush(expired)).thenReturn(expired);
        assertEquals(TenderStatus.CLOSED, tenderService.close(31L).status());

        // Cancel succeeds on closed tender
        assertEquals(TenderStatus.CANCELLED, tenderService.cancel(31L, new TenderDtos.CancelTenderRequest("Budget frozen")).status());

        // Awarded cannot be cancelled
        Tender awarded = tenderWithId(32L, buyerOrg, buyerUser, TenderStatus.AWARDED, NOW.minusSeconds(30));
        when(tenderRepository.findLockedById(32L)).thenReturn(Optional.of(awarded));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () -> tenderService.cancel(32L, null)).getStatus());
    }

    private void authenticateAs(User user, String role) {
        SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(
                user.getEmail(),
                null,
                List.of(new SimpleGrantedAuthority(SecurityRoles.ROLE_PREFIX + role))
            )
        );
        when(userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(user.getEmail()))
            .thenReturn(Optional.of(user));
    }

    private Organization orgWithId(Long id, String name, OrgType type) {
        Organization org = new Organization(name, "REG-" + id, type);
        ReflectionTestUtils.setField(org, "id", id);
        return org;
    }

    private User userWithId(Long id, String email, String fullName, Organization org, String roleName) {
        User user = new User(email, "hashed", fullName, org, true);
        ReflectionTestUtils.setField(user, "id", id);
        Role role = new Role(roleName);
        ReflectionTestUtils.setField(role, "id", id);
        user.addRole(role);
        return user;
    }

    private Tender tenderWithId(Long id, Organization org, User creator, TenderStatus status, Instant deadline) {
        Tender tender = new Tender(
            "TH-2026-" + id,
            "Procurement Item " + id,
            "Detailed technical specification for procurement item " + id,
            org,
            creator,
            status,
            deadline,
            new BigDecimal("20000.00")
        );
        ReflectionTestUtils.setField(tender, "id", id);
        assertNotNull(tender.getId());
        return tender;
    }
}
