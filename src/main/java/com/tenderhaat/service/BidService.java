package com.tenderhaat.service;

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
import com.tenderhaat.pattern.BidValidationContext;
import com.tenderhaat.pattern.BidValidationContext.BidValidationOperation;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

@Service
public class BidService {

    private final BidRepository bidRepository;
    private final TenderRepository tenderRepository;
    private final UserRepository userRepository;
    private final AuditLogRepository auditLogRepository;
    private final BidValidationChain validationChain;
    private final Clock clock;

    public BidService(
        BidRepository bidRepository,
        TenderRepository tenderRepository,
        UserRepository userRepository,
        AuditLogRepository auditLogRepository,
        BidValidationChain validationChain,
        Clock clock
    ) {
        this.bidRepository = bidRepository;
        this.tenderRepository = tenderRepository;
        this.userRepository = userRepository;
        this.auditLogRepository = auditLogRepository;
        this.validationChain = validationChain;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public BidDtos.BidResponse submitBid(BidDtos.SubmitBidRequest request) {
        User seller = requireActiveSellerUser();
        Tender tender = tenderRepository.findLockedById(request.tenderId())
            .orElseThrow(() -> ApiException.notFound("Tender"));

        Bid existingOrgBid = bidRepository
            .findByTenderIdAndSupplierOrgId(tender.getId(), seller.getOrganization().getId())
            .orElse(null);

        Instant now = clock.instant();
        String trimmedProposal = request.technicalProposal() == null ? null : request.technicalProposal().trim();

        validationChain.validate(new BidValidationContext(
            BidValidationOperation.SUBMIT,
            tender,
            seller.getOrganization(),
            seller,
            existingOrgBid,
            request.amount(),
            trimmedProposal,
            now
        ));

        Bid target;
        String auditAction;
        if (existingOrgBid != null && existingOrgBid.getStatus() == BidStatus.WITHDRAWN) {
            // Reactivate the withdrawn supplier row to preserve uq_bid_tender_supplier.
            existingOrgBid.setAmount(request.amount());
            existingOrgBid.setTechnicalProposal(trimmedProposal);
            existingOrgBid.setSubmittedBy(seller);
            existingOrgBid.setStatus(BidStatus.SUBMITTED);
            target = existingOrgBid;
            auditAction = "BID_RESUBMITTED";
        } else {
            target = new Bid(
                tender,
                seller.getOrganization(),
                seller,
                request.amount(),
                trimmedProposal,
                BidStatus.SUBMITTED
            );
            auditAction = "BID_SUBMITTED";
        }

        Bid saved = bidRepository.saveAndFlush(target);
        // Never log bid amount or proposal text before opening.
        recordAudit(seller, auditAction, saved.getId(), "Sealed bid recorded for tender " + tender.getTenderCode());
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<BidDtos.BidResponse> listOwnBids() {
        User seller = requireActiveSellerUser();
        return bidRepository.findBySupplierOrgIdOrderBySubmittedAtDesc(seller.getOrganization().getId()).stream()
            .map(this::toResponse)
            .toList();
    }

    @Transactional(readOnly = true)
    public BidDtos.BidResponse getBidDetail(Long bidId) {
        User caller = requireAuthenticatedActiveUser();
        Bid bid = bidRepository.findById(bidId)
            .orElseThrow(() -> ApiException.notFound("Bid"));

        boolean isSeller = hasRole(caller, SecurityRoles.SELLER);
        boolean isBuyer = hasRole(caller, SecurityRoles.BUYER);
        boolean isAdmin = hasRole(caller, SecurityRoles.ADMIN);

        if (isSeller) {
            if (!isOwningSupplierOrg(caller, bid)) {
                throw ApiException.forbidden("Suppliers can only view their own organization's bids");
            }
            return toResponse(bid);
        }

        if (isBuyer || isAdmin) {
            Tender tender = bid.getTender();
            if (isBuyer && !isAdmin && !isOwningBuyerOrg(caller, tender)) {
                throw ApiException.forbidden("Only the owning buyer organization can inspect this tender's bids");
            }
            assertSealedBidsCanBeOpened(tender);
            if (bid.getStatus() == BidStatus.WITHDRAWN) {
                throw ApiException.forbidden("Withdrawn bids are excluded from opened bid inspection");
            }
            return toResponse(bid);
        }

        throw ApiException.forbidden("Insufficient permissions to view bid");
    }

    @Transactional
    public BidDtos.BidResponse updateBid(Long bidId, BidDtos.UpdateBidRequest request) {
        User seller = requireActiveSellerUser();
        Bid bid = bidRepository.findById(bidId)
            .orElseThrow(() -> ApiException.notFound("Bid"));
        Tender tender = tenderRepository.findLockedById(bid.getTender().getId())
            .orElseThrow(() -> ApiException.notFound("Tender"));

        Instant now = clock.instant();
        String trimmedProposal = request.technicalProposal() == null ? null : request.technicalProposal().trim();

        validationChain.validate(new BidValidationContext(
            BidValidationOperation.UPDATE,
            tender,
            seller.getOrganization(),
            seller,
            bid,
            request.amount(),
            trimmedProposal,
            now
        ));

        bid.setAmount(request.amount());
        bid.setTechnicalProposal(trimmedProposal);
        bid.setSubmittedBy(seller);

        Bid saved = bidRepository.saveAndFlush(bid);
        recordAudit(seller, "BID_UPDATED", saved.getId(), "Sealed bid updated for tender " + tender.getTenderCode());
        return toResponse(saved);
    }

    @Transactional
    public void withdrawBid(Long bidId) {
        User seller = requireActiveSellerUser();
        Bid bid = bidRepository.findById(bidId)
            .orElseThrow(() -> ApiException.notFound("Bid"));
        Tender tender = tenderRepository.findLockedById(bid.getTender().getId())
            .orElseThrow(() -> ApiException.notFound("Tender"));

        Instant now = clock.instant();
        validationChain.validate(new BidValidationContext(
            BidValidationOperation.WITHDRAW,
            tender,
            seller.getOrganization(),
            seller,
            bid,
            null,
            null,
            now
        ));

        bid.setStatus(BidStatus.WITHDRAWN);
        Bid saved = bidRepository.saveAndFlush(bid);
        recordAudit(seller, "BID_WITHDRAWN", saved.getId(), "Sealed bid withdrawn for tender " + tender.getTenderCode());
    }

    @Transactional(readOnly = true)
    public List<BidDtos.BidResponse> getOpenedBidsForTender(Long tenderId) {
        User caller = requireAuthenticatedActiveUser();
        boolean isAdmin = hasRole(caller, SecurityRoles.ADMIN);
        boolean isBuyer = hasRole(caller, SecurityRoles.BUYER);
        if (!isAdmin && !isBuyer) {
            throw ApiException.forbidden("Only the owning buyer or evaluation admin can open tender bids");
        }

        Tender tender = tenderRepository.findWithDetailsById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));

        if (isBuyer && !isAdmin && !isOwningBuyerOrg(caller, tender)) {
            throw ApiException.forbidden("Only the owning buyer organization can open this tender's bids");
        }

        assertSealedBidsCanBeOpened(tender);

        return bidRepository.findOpenedBidsByTenderId(tenderId).stream()
            .filter(bid -> bid.getStatus() != BidStatus.WITHDRAWN)
            .map(this::toResponse)
            .toList();
    }

    private void assertSealedBidsCanBeOpened(Tender tender) {
        if (tender == null) {
            throw ApiException.notFound("Tender");
        }
        boolean closedOrAwarded = tender.getStatus() == TenderStatus.CLOSED
            || tender.getStatus() == TenderStatus.AWARDED;
        Instant now = clock.instant();
        boolean deadlinePassed = tender.getSubmissionDeadline() != null
            && !now.isBefore(tender.getSubmissionDeadline());
        if (!closedOrAwarded || !deadlinePassed) {
            throw ApiException.forbidden(
                "Sealed bids cannot be opened before the submission deadline and tender closure"
            );
        }
    }

    private User requireAuthenticatedActiveUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
            || "anonymousUser".equals(authentication.getPrincipal())
            || authentication.getName() == null || authentication.getName().isBlank()) {
            throw ApiException.unauthorized("Authentication required");
        }
        String email = authentication.getName().trim().toLowerCase(Locale.ROOT);
        User user = userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(email)
            .orElseThrow(() -> ApiException.unauthorized("Authenticated user account not found"));
        if (!user.isActive()) {
            throw ApiException.forbidden("Account is disabled");
        }
        return user;
    }

    private User requireActiveSellerUser() {
        User user = requireAuthenticatedActiveUser();
        if (!hasRole(user, SecurityRoles.SELLER)) {
            throw ApiException.forbidden("Seller role is required to manage bids");
        }
        Organization org = user.getOrganization();
        if (org == null || (org.getOrgType() != OrgType.SUPPLIER && org.getOrgType() != OrgType.BOTH)) {
            throw ApiException.forbidden("Supplier organization membership is required");
        }
        return user;
    }

    private boolean isOwningSupplierOrg(User user, Bid bid) {
        return user.getOrganization() != null
            && bid.getSupplierOrg() != null
            && user.getOrganization().getId() != null
            && user.getOrganization().getId().equals(bid.getSupplierOrg().getId());
    }

    private boolean isOwningBuyerOrg(User user, Tender tender) {
        return user.getOrganization() != null
            && tender.getBuyerOrg() != null
            && user.getOrganization().getId() != null
            && user.getOrganization().getId().equals(tender.getBuyerOrg().getId());
    }

    private boolean hasRole(User user, String roleName) {
        return user.getRoles().stream()
            .map(Role::getName)
            .anyMatch(name -> roleName.equalsIgnoreCase(name));
    }

    private void recordAudit(User actor, String action, Long bidId, String details) {
        auditLogRepository.save(new AuditLog(actor, action, "Bid", String.valueOf(bidId), details));
    }

    private BidDtos.BidResponse toResponse(Bid bid) {
        Tender tender = bid.getTender();
        Organization supplier = bid.getSupplierOrg();
        User submittedBy = bid.getSubmittedBy();
        return new BidDtos.BidResponse(
            bid.getId(),
            tender != null ? tender.getId() : null,
            tender != null ? tender.getTenderCode() : null,
            tender != null ? tender.getTitle() : null,
            supplier != null ? supplier.getId() : null,
            supplier != null ? supplier.getName() : null,
            submittedBy != null ? submittedBy.getId() : null,
            submittedBy != null ? submittedBy.getFullName() : null,
            bid.getAmount(),
            bid.getTechnicalProposal(),
            bid.getStatus(),
            bid.getSubmittedAt()
        );
    }
}
