package com.tenderhaat.unit;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.OrgType;
import com.tenderhaat.domain.model.Organization;
import com.tenderhaat.domain.model.Role;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.pattern.AbstractBidValidationHandler;
import com.tenderhaat.pattern.BidAmountAndProposalHandler;
import com.tenderhaat.pattern.BidDeadlineHandler;
import com.tenderhaat.pattern.BidValidationChain;
import com.tenderhaat.pattern.BidValidationContext;
import com.tenderhaat.pattern.BidValidationContext.BidValidationOperation;
import com.tenderhaat.pattern.DuplicateAndWithdrawStateHandler;
import com.tenderhaat.pattern.SupplierEligibilityHandler;
import com.tenderhaat.pattern.TenderOpenForBiddingHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BidValidationChainTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    private Organization buyerOrg;
    private Organization supplierOrg;
    private Organization otherSupplierOrg;
    private User buyerUser;
    private User sellerUser;
    private Tender openTender;

    @BeforeEach
    void setUp() {
        buyerOrg = org(1L, "KUET Buyer", OrgType.BUYER);
        supplierOrg = org(2L, "Padma Suppliers", OrgType.SUPPLIER);
        otherSupplierOrg = org(3L, "Meghna Traders", OrgType.SUPPLIER);

        buyerUser = user(10L, "buyer@kuet.test", buyerOrg, SecurityRoles.BUYER, true);
        sellerUser = user(11L, "seller@padma.test", supplierOrg, SecurityRoles.SELLER, true);

        openTender = new Tender(
            "TH-2026-01",
            "Server Hardware",
            "Supply rack servers with 3 years support",
            buyerOrg,
            buyerUser,
            TenderStatus.PUBLISHED,
            NOW.plusSeconds(3600),
            new BigDecimal("50000.00")
        );
        ReflectionTestUtils.setField(openTender, "id", 100L);
    }

    @Test
    void supplierEligibilityHandlerEnforcesRoleOrgAndOwnership() {
        var handler = new SupplierEligibilityHandler();

        assertDoesNotThrow(() -> handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("40000.00"), "Full proposal", NOW)));

        User inactiveSeller = user(12L, "off@padma.test", supplierOrg, SecurityRoles.SELLER, false);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, inactiveSeller, null, new BigDecimal("40000.00"), "Proposal", NOW))).getStatus());

        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.SUBMIT, openTender, buyerOrg, buyerUser, null, new BigDecimal("40000.00"), "Proposal", NOW))).getStatus());

        // Same org cannot bid on its own buyer tender
        Organization dualOrg = org(4L, "Self Org", OrgType.BOTH);
        User dualSeller = user(13L, "dual@self.test", dualOrg, SecurityRoles.SELLER, true);
        Tender selfTender = new Tender("TH-SELF", "Title", "Description here", dualOrg, dualSeller, TenderStatus.PUBLISHED, NOW.plusSeconds(3600), new BigDecimal("10000.00"));
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.SUBMIT, selfTender, dualOrg, dualSeller, null, new BigDecimal("5000.00"), "Proposal", NOW))).getStatus());

        // Another supplier cannot update or withdraw
        Bid otherBid = new Bid(openTender, otherSupplierOrg, sellerUser, new BigDecimal("35000.00"), "Proposal", BidStatus.SUBMITTED);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.UPDATE, openTender, supplierOrg, sellerUser, otherBid, new BigDecimal("34000.00"), "Updated", NOW))).getStatus());
    }

    @Test
    void tenderOpenForBiddingHandlerAllowsOnlyPublishedTenders() {
        var handler = new TenderOpenForBiddingHandler();

        assertDoesNotThrow(() -> handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("40000.00"), "Proposal", NOW)));

        for (TenderStatus nonOpen : new TenderStatus[]{TenderStatus.DRAFT, TenderStatus.CLOSED, TenderStatus.AWARDED, TenderStatus.CANCELLED}) {
            openTender.setStatus(nonOpen);
            ApiException ex = assertThrows(ApiException.class, () ->
                handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("40000.00"), "Proposal", NOW)));
            assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        }
    }

    @Test
    void bidDeadlineHandlerRejectsAtOrAfterDeadline() {
        var handler = new BidDeadlineHandler();

        assertDoesNotThrow(() -> handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("40000.00"), "Proposal", NOW)));

        Instant atDeadline = openTender.getSubmissionDeadline();
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("40000.00"), "Proposal", atDeadline))).getStatus());

        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.UPDATE, openTender, supplierOrg, sellerUser, null, new BigDecimal("40000.00"), "Proposal", atDeadline.plusSeconds(1)))).getStatus());
    }

    @Test
    void duplicateAndWithdrawStateHandlerBlocksDuplicateActiveAndAllowsWithdrawnResubmit() {
        var handler = new DuplicateAndWithdrawStateHandler();

        Bid activeBid = new Bid(openTender, supplierOrg, sellerUser, new BigDecimal("40000.00"), "Proposal", BidStatus.SUBMITTED);
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, activeBid, new BigDecimal("39000.00"), "New", NOW))).getStatus());

        Bid withdrawnBid = new Bid(openTender, supplierOrg, sellerUser, new BigDecimal("40000.00"), "Proposal", BidStatus.WITHDRAWN);
        assertDoesNotThrow(() ->
            handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, withdrawnBid, new BigDecimal("39000.00"), "Resubmitted", NOW)));

        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.UPDATE, openTender, supplierOrg, sellerUser, withdrawnBid, new BigDecimal("39000.00"), "Edit", NOW))).getStatus());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.WITHDRAW, openTender, supplierOrg, sellerUser, withdrawnBid, null, null, NOW))).getStatus());
    }

    @Test
    void bidAmountAndProposalHandlerEnforcesPositiveBudgetCeilingAndProposal() {
        var handler = new BidAmountAndProposalHandler();

        assertDoesNotThrow(() -> handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("50000.00"), "Valid technical proposal", NOW)));

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, BigDecimal.ZERO, "Proposal", NOW))).getStatus());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("50000.01"), "Proposal", NOW))).getStatus());

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class, () ->
            handler.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("40000.00"), "   ", NOW))).getStatus());

        assertDoesNotThrow(() -> handler.validate(context(BidValidationOperation.WITHDRAW, openTender, supplierOrg, sellerUser, null, null, null, NOW)));
    }

    @Test
    void chainShortCircuitsOnFirstFailure() {
        AtomicBoolean downstreamInvoked = new AtomicBoolean(false);
        var head = new TenderOpenForBiddingHandler();
        head.setNext(new AbstractBidValidationHandler() {
            @Override
            protected void doValidate(BidValidationContext context) {
                downstreamInvoked.set(true);
            }
        });

        openTender.setStatus(TenderStatus.CLOSED);
        assertThrows(ApiException.class, () ->
            head.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("40000.00"), "Proposal", NOW)));
        assertFalse(downstreamInvoked.get());

        // Full assembled chain passes for valid submit
        openTender.setStatus(TenderStatus.PUBLISHED);
        var chain = new BidValidationChain();
        assertDoesNotThrow(() ->
            chain.validate(context(BidValidationOperation.SUBMIT, openTender, supplierOrg, sellerUser, null, new BigDecimal("42000.00"), "Compliant proposal", NOW)));
    }

    private BidValidationContext context(
        BidValidationOperation op,
        Tender tender,
        Organization org,
        User seller,
        Bid existing,
        BigDecimal amount,
        String proposal,
        Instant now
    ) {
        return new BidValidationContext(op, tender, org, seller, existing, amount, proposal, now);
    }

    private Organization org(Long id, String name, OrgType type) {
        Organization o = new Organization(name, "REG-" + id, type);
        ReflectionTestUtils.setField(o, "id", id);
        return o;
    }

    private User user(Long id, String email, Organization org, String roleName, boolean active) {
        User u = new User(email, "hash", "User " + id, org, active);
        ReflectionTestUtils.setField(u, "id", id);
        Role role = new Role(roleName);
        ReflectionTestUtils.setField(role, "id", id);
        u.addRole(role);
        return u;
    }
}
