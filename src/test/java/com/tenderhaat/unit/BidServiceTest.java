package com.tenderhaat.unit;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.AuditLog;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.AuditLogRepository;
import com.tenderhaat.domain.repository.BidRepository;
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.domain.repository.UserRepository;
import com.tenderhaat.dto.BidDtos;
import com.tenderhaat.pattern.BidValidationChain;
import com.tenderhaat.service.BidService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BidServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Mock
    private BidRepository bidRepository;

    @Mock
    private TenderRepository tenderRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private AuditLogRepository auditLogRepository;

    private BidService bidService;

    private Organization buyerOrg;
    private Organization otherBuyerOrg;
    private Organization supplierOrg;
    private Organization otherSupplierOrg;
    private User buyerUser;
    private User otherBuyerUser;
    private User sellerUser;
    private User otherSellerUser;
    private User adminUser;
    private Tender openTender;

    @BeforeEach
    void setUp() {
        bidService = new BidService(
            bidRepository,
            tenderRepository,
            userRepository,
            auditLogRepository,
            new BidValidationChain(),
            FIXED_CLOCK
        );

        buyerOrg = orgWithId(10L, "KUET Store", OrgType.BUYER);
        otherBuyerOrg = orgWithId(11L, "Other Ministry", OrgType.BUYER);
        supplierOrg = orgWithId(20L, "Padma Tech", OrgType.SUPPLIER);
        otherSupplierOrg = orgWithId(21L, "Meghna Systems", OrgType.SUPPLIER);

        buyerUser = userWithId(100L, "buyer@kuet.test", "Buyer", buyerOrg, SecurityRoles.BUYER);
        otherBuyerUser = userWithId(101L, "other@ministry.test", "Other Buyer", otherBuyerOrg, SecurityRoles.BUYER);
        sellerUser = userWithId(102L, "seller@padma.test", "Seller One", supplierOrg, SecurityRoles.SELLER);
        otherSellerUser = userWithId(103L, "seller@meghna.test", "Seller Two", otherSupplierOrg, SecurityRoles.SELLER);
        adminUser = userWithId(104L, "admin@tenderhaat.test", "Committee Admin", null, SecurityRoles.ADMIN);

        openTender = tenderWithId(50L, buyerOrg, buyerUser, TenderStatus.PUBLISHED, NOW.plusSeconds(3600));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sellerSubmitsSealedBidAndAuditLogOmitsPriceAndProposal() {
        authenticateAs(sellerUser, SecurityRoles.SELLER);
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(openTender));
        when(bidRepository.findByTenderIdAndSupplierOrgId(50L, 20L)).thenReturn(Optional.empty());
        when(bidRepository.saveAndFlush(any(Bid.class))).thenAnswer(inv -> {
            Bid b = inv.getArgument(0);
            ReflectionTestUtils.setField(b, "id", 500L);
            return b;
        });

        BidDtos.BidResponse response = bidService.submitBid(new BidDtos.SubmitBidRequest(
            50L,
            new BigDecimal("18500.00"),
            "Full technical specification with 3-year warranty"
        ));

        assertEquals(500L, response.id());
        assertEquals(BidStatus.SUBMITTED, response.status());
        assertEquals(new BigDecimal("18500.00"), response.amount());

        ArgumentCaptor<AuditLog> logCaptor = ArgumentCaptor.forClass(AuditLog.class);
        verify(auditLogRepository).save(logCaptor.capture());
        String details = logCaptor.getValue().getDetails();
        assertFalse(details.contains("18500"));
        assertFalse(details.contains("warranty"));
    }

    @Test
    void duplicateActiveBidRejectedWhileWithdrawnBidCanResubmitBeforeDeadline() {
        authenticateAs(sellerUser, SecurityRoles.SELLER);
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(openTender));

        Bid active = bidWithId(501L, openTender, supplierOrg, sellerUser, new BigDecimal("17000.00"), BidStatus.SUBMITTED);
        when(bidRepository.findByTenderIdAndSupplierOrgId(50L, 20L)).thenReturn(Optional.of(active));

        ApiException dupEx = assertThrows(ApiException.class, () ->
            bidService.submitBid(new BidDtos.SubmitBidRequest(50L, new BigDecimal("16000.00"), "Second bid attempt")));
        assertEquals(HttpStatus.CONFLICT, dupEx.getStatus());

        // Withdrawn bid reactivated in place to preserve uq_bid_tender_supplier
        active.setStatus(BidStatus.WITHDRAWN);
        when(bidRepository.saveAndFlush(active)).thenReturn(active);

        BidDtos.BidResponse resubmitted = bidService.submitBid(
            new BidDtos.SubmitBidRequest(50L, new BigDecimal("16500.00"), "Revised technical offer")
        );
        assertEquals(501L, resubmitted.id());
        assertEquals(BidStatus.SUBMITTED, resubmitted.status());
        assertEquals(new BigDecimal("16500.00"), resubmitted.amount());
    }

    @Test
    void sellerCanListUpdateAndWithdrawOwnBidOnlyBeforeDeadline() {
        authenticateAs(sellerUser, SecurityRoles.SELLER);
        Bid ownBid = bidWithId(502L, openTender, supplierOrg, sellerUser, new BigDecimal("15000.00"), BidStatus.SUBMITTED);

        when(bidRepository.findBySupplierOrgIdOrderBySubmittedAtDesc(20L)).thenReturn(List.of(ownBid));
        assertEquals(1, bidService.listOwnBids().size());

        when(bidRepository.findById(502L)).thenReturn(Optional.of(ownBid));
        when(tenderRepository.findLockedById(50L)).thenReturn(Optional.of(openTender));
        when(bidRepository.saveAndFlush(ownBid)).thenReturn(ownBid);

        BidDtos.BidResponse updated = bidService.updateBid(
            502L,
            new BidDtos.UpdateBidRequest(new BigDecimal("14500.00"), "Updated technical compliance")
        );
        assertEquals(new BigDecimal("14500.00"), updated.amount());

        bidService.withdrawBid(502L);
        assertEquals(BidStatus.WITHDRAWN, ownBid.getStatus());

        // Cannot update or withdraw after withdrawal
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
            bidService.updateBid(502L, new BidDtos.UpdateBidRequest(new BigDecimal("14000.00"), "After withdraw"))).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
            bidService.withdrawBid(502L)).getStatus());

        // Another seller cannot modify or withdraw
        authenticateAs(otherSellerUser, SecurityRoles.SELLER);
        ownBid.setStatus(BidStatus.SUBMITTED);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () ->
            bidService.updateBid(502L, new BidDtos.UpdateBidRequest(new BigDecimal("14000.00"), "Hijack"))).getStatus());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () ->
            bidService.withdrawBid(502L)).getStatus());
    }

    @Test
    void sealedBidsRemainConfidentialUntilDeadlineAndTenderClosure() {
        Bid supplierBid = bidWithId(600L, openTender, supplierOrg, sellerUser, new BigDecimal("18000.00"), BidStatus.SUBMITTED);
        when(bidRepository.findById(600L)).thenReturn(Optional.of(supplierBid));
        when(tenderRepository.findWithDetailsById(50L)).thenReturn(Optional.of(openTender));

        // Other seller can never view private bid
        authenticateAs(otherSellerUser, SecurityRoles.SELLER);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getBidDetail(600L)).getStatus());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getOpenedBidsForTender(50L)).getStatus());

        // Seller can view own bid before deadline
        authenticateAs(sellerUser, SecurityRoles.SELLER);
        assertEquals(600L, bidService.getBidDetail(600L).id());

        // Buyer and Admin blocked while tender is PUBLISHED (before deadline and close)
        authenticateAs(buyerUser, SecurityRoles.BUYER);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getOpenedBidsForTender(50L)).getStatus());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getBidDetail(600L)).getStatus());

        authenticateAs(adminUser, SecurityRoles.ADMIN);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getOpenedBidsForTender(50L)).getStatus());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getBidDetail(600L)).getStatus());

        // Even if tender is CLOSED, if deadline is still in future, opening is blocked
        openTender.setStatus(TenderStatus.CLOSED);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getOpenedBidsForTender(50L)).getStatus());

        // Cancelled before deadline also keeps bids confidential
        openTender.setStatus(TenderStatus.CANCELLED);
        authenticateAs(buyerUser, SecurityRoles.BUYER);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getOpenedBidsForTender(50L)).getStatus());
    }

    @Test
    void owningBuyerAndAdminCanOpenNonWithdrawnBidsAfterDeadlineAndClosure() {
        Tender closedExpired = tenderWithId(51L, buyerOrg, buyerUser, TenderStatus.CLOSED, NOW.minusSeconds(60));
        Bid activeBid = bidWithId(700L, closedExpired, supplierOrg, sellerUser, new BigDecimal("19000.00"), BidStatus.SUBMITTED);
        Bid withdrawnBid = bidWithId(701L, closedExpired, otherSupplierOrg, otherSellerUser, new BigDecimal("17500.00"), BidStatus.WITHDRAWN);

        when(tenderRepository.findWithDetailsById(51L)).thenReturn(Optional.of(closedExpired));
        when(bidRepository.findOpenedBidsByTenderId(51L)).thenReturn(List.of(activeBid, withdrawnBid));

        // Unrelated buyer forbidden
        authenticateAs(otherBuyerUser, SecurityRoles.BUYER);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () -> bidService.getOpenedBidsForTender(51L)).getStatus());

        // Owning buyer sees only non-withdrawn bids
        authenticateAs(buyerUser, SecurityRoles.BUYER);
        List<BidDtos.BidResponse> openedByBuyer = bidService.getOpenedBidsForTender(51L);
        assertEquals(1, openedByBuyer.size());
        assertEquals(700L, openedByBuyer.getFirst().id());

        // Admin sees opened bids
        authenticateAs(adminUser, SecurityRoles.ADMIN);
        List<BidDtos.BidResponse> openedByAdmin = bidService.getOpenedBidsForTender(51L);
        assertEquals(1, openedByAdmin.size());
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
            "Procurement " + id,
            "Technical specifications for tender " + id,
            org,
            creator,
            status,
            deadline,
            new BigDecimal("25000.00")
        );
        ReflectionTestUtils.setField(tender, "id", id);
        return tender;
    }

    private Bid bidWithId(Long id, Tender tender, Organization supplier, User submitter, BigDecimal amount, BidStatus status) {
        Bid bid = new Bid(tender, supplier, submitter, amount, "Comprehensive proposal " + id, status);
        ReflectionTestUtils.setField(bid, "id", id);
        return bid;
    }
}
