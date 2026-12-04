package com.tenderhaat.service;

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
import com.tenderhaat.pattern.TenderSpecifications;
import com.tenderhaat.pattern.TenderStateMachine;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class TenderService {

    private static final DateTimeFormatter CODE_DATE_FORMAT =
        DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final TenderRepository tenderRepository;
    private final UserRepository userRepository;
    private final AuditLogRepository auditLogRepository;
    private final TenderStateMachine stateMachine;
    private final Clock clock;

    public TenderService(
        TenderRepository tenderRepository,
        UserRepository userRepository,
        AuditLogRepository auditLogRepository,
        TenderStateMachine stateMachine,
        Clock clock
    ) {
        this.tenderRepository = tenderRepository;
        this.userRepository = userRepository;
        this.auditLogRepository = auditLogRepository;
        this.stateMachine = stateMachine;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public TenderDtos.TenderDetailResponse createDraft(TenderDtos.CreateTenderRequest request) {
        User buyer = requireActiveBuyerUser();
        Instant now = clock.instant();
        validateDraftInputs(request.title(), request.description(), request.submissionDeadline(), request.estimatedBudget(), now);

        String tenderCode = resolveUniqueTenderCode(request.tenderCode(), now);
        Tender tender = new Tender(
            tenderCode,
            request.title().trim(),
            request.description().trim(),
            buyer.getOrganization(),
            buyer,
            TenderStatus.DRAFT,
            request.submissionDeadline(),
            request.estimatedBudget()
        );

        Tender saved = tenderRepository.saveAndFlush(tender);
        recordAudit(buyer, "TENDER_CREATED", saved.getId(), "Created draft tender " + saved.getTenderCode());
        return toDetailResponse(saved, now);
    }

    @Transactional(readOnly = true)
    public List<TenderDtos.TenderSummaryResponse> listOwnTenders(TenderStatus status, String keyword) {
        User buyer = requireActiveBuyerUser();
        Instant now = clock.instant();
        Specification<Tender> spec = TenderSpecifications.buildBuyerOwnSpec(
            buyer.getOrganization().getId(),
            status,
            keyword
        );
        return tenderRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "createdAt")).stream()
            .map(tender -> toSummaryResponse(tender, now))
            .toList();
    }

    @Transactional(readOnly = true)
    public List<TenderDtos.TenderSummaryResponse> browsePublicTenders(
        TenderStatus status,
        String keyword,
        BigDecimal minBudget,
        BigDecimal maxBudget,
        boolean openOnly
    ) {
        if (minBudget != null && maxBudget != null && minBudget.compareTo(maxBudget) > 0) {
            throw ApiException.badRequest("Minimum budget cannot exceed maximum budget");
        }
        Instant now = clock.instant();
        Specification<Tender> spec = TenderSpecifications.buildPublicBrowseSpec(
            status,
            keyword,
            minBudget,
            maxBudget,
            openOnly,
            now
        );
        return tenderRepository.findAll(spec, Sort.by(Sort.Direction.ASC, "submissionDeadline")).stream()
            .map(tender -> toSummaryResponse(tender, now))
            .toList();
    }

    @Transactional(readOnly = true)
    public TenderDtos.TenderDetailResponse getTenderDetail(Long tenderId) {
        Tender tender = tenderRepository.findWithDetailsById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        Instant now = clock.instant();

        if (tender.getStatus() == TenderStatus.DRAFT) {
            User buyer = resolveAuthenticatedActiveUserOrNull();
            if (buyer == null || !hasRole(buyer, SecurityRoles.BUYER) || !isOwningBuyerOrg(buyer, tender)) {
                throw ApiException.forbidden("Draft tenders are private to the owning buyer organization");
            }
        } else if (tender.getStatus() == TenderStatus.CANCELLED) {
            User user = resolveAuthenticatedActiveUserOrNull();
            boolean isAdmin = user != null && hasRole(user, SecurityRoles.ADMIN);
            boolean isOwningBuyer = user != null && hasRole(user, SecurityRoles.BUYER) && isOwningBuyerOrg(user, tender);
            if (!isAdmin && !isOwningBuyer) {
                throw ApiException.forbidden("Cancelled tenders are not publicly accessible");
            }
        }

        return toDetailResponse(tender, now);
    }

    @Transactional
    public TenderDtos.TenderDetailResponse updateDraft(Long tenderId, TenderDtos.UpdateTenderRequest request) {
        User buyer = requireActiveBuyerUser();
        Tender tender = tenderRepository.findLockedById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        assertOwningBuyer(buyer, tender);
        stateMachine.assertEditable(tender);

        Instant now = clock.instant();
        validateDraftInputs(request.title(), request.description(), request.submissionDeadline(), request.estimatedBudget(), now);

        tender.setTitle(request.title().trim());
        tender.setDescription(request.description().trim());
        tender.setSubmissionDeadline(request.submissionDeadline());
        tender.setEstimatedBudget(request.estimatedBudget());

        Tender saved = tenderRepository.saveAndFlush(tender);
        recordAudit(buyer, "TENDER_UPDATED", saved.getId(), "Updated draft tender " + saved.getTenderCode());
        return toDetailResponse(saved, now);
    }

    @Transactional
    public void deleteDraft(Long tenderId) {
        User buyer = requireActiveBuyerUser();
        Tender tender = tenderRepository.findLockedById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        assertOwningBuyer(buyer, tender);
        stateMachine.assertEditable(tender);

        String code = tender.getTenderCode();
        tenderRepository.delete(tender);
        recordAudit(buyer, "TENDER_DELETED", tenderId, "Deleted draft tender " + code);
    }

    @Transactional
    public TenderDtos.TenderDetailResponse publish(Long tenderId) {
        User buyer = requireActiveBuyerUser();
        Tender tender = tenderRepository.findLockedById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        assertOwningBuyer(buyer, tender);

        Instant now = clock.instant();
        stateMachine.publish(tender, now);

        Tender saved = tenderRepository.saveAndFlush(tender);
        recordAudit(buyer, "TENDER_PUBLISHED", saved.getId(), "Published tender " + saved.getTenderCode());
        return toDetailResponse(saved, now);
    }

    @Transactional
    public TenderDtos.TenderDetailResponse close(Long tenderId) {
        User buyer = requireActiveBuyerUser();
        Tender tender = tenderRepository.findLockedById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        assertOwningBuyer(buyer, tender);

        Instant now = clock.instant();
        stateMachine.close(tender, now);

        Tender saved = tenderRepository.saveAndFlush(tender);
        recordAudit(buyer, "TENDER_CLOSED", saved.getId(), "Closed tender " + saved.getTenderCode());
        return toDetailResponse(saved, now);
    }

    @Transactional
    public TenderDtos.TenderDetailResponse cancel(Long tenderId, TenderDtos.CancelTenderRequest request) {
        User buyer = requireActiveBuyerUser();
        Tender tender = tenderRepository.findLockedById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        assertOwningBuyer(buyer, tender);

        TenderStatus previousStatus = tender.getStatus();
        stateMachine.cancel(tender);

        Tender saved = tenderRepository.saveAndFlush(tender);
        String reason = request != null && request.reason() != null && !request.reason().isBlank()
            ? request.reason().trim()
            : "Cancelled by owning buyer";
        recordAudit(
            buyer,
            "TENDER_CANCELLED",
            saved.getId(),
            "Cancelled tender " + saved.getTenderCode() + " from " + previousStatus + ": " + reason
        );
        return toDetailResponse(saved, clock.instant());
    }

    private void validateDraftInputs(
        String title,
        String description,
        Instant deadline,
        BigDecimal budget,
        Instant now
    ) {
        if (title == null || title.isBlank()) {
            throw ApiException.badRequest("Title is required");
        }
        if (description == null || description.isBlank()) {
            throw ApiException.badRequest("Description is required");
        }
        if (deadline == null || !deadline.isAfter(now)) {
            throw ApiException.badRequest("Submission deadline must be in the future");
        }
        if (budget == null || budget.compareTo(BigDecimal.ZERO) <= 0) {
            throw ApiException.badRequest("Estimated budget must be greater than zero");
        }
    }

    private String resolveUniqueTenderCode(String requestedCode, Instant now) {
        String code;
        if (requestedCode != null && !requestedCode.isBlank()) {
            code = requestedCode.trim().toUpperCase(Locale.ROOT);
            if (code.length() > 64) {
                throw ApiException.badRequest("Tender code must not exceed 64 characters");
            }
            if (tenderRepository.existsByTenderCodeIgnoreCase(code)) {
                throw ApiException.conflict("Tender code already exists");
            }
            return code;
        }

        String datePart = CODE_DATE_FORMAT.format(now);
        for (int attempt = 0; attempt < 5; attempt++) {
            String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
            code = "TH-" + datePart + "-" + suffix;
            if (!tenderRepository.existsByTenderCodeIgnoreCase(code)) {
                return code;
            }
        }
        throw ApiException.conflict("Could not allocate unique tender code");
    }

    private User requireActiveBuyerUser() {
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
        boolean hasBuyerRole = hasRole(user, SecurityRoles.BUYER) || hasAuthority(authentication, SecurityRoles.ROLE_BUYER);
        if (!hasBuyerRole) {
            throw ApiException.forbidden("Buyer role is required for tender management");
        }
        Organization org = user.getOrganization();
        if (org == null || (org.getOrgType() != OrgType.BUYER && org.getOrgType() != OrgType.BOTH)) {
            throw ApiException.forbidden("Buyer organization membership is required");
        }
        return user;
    }

    private User resolveAuthenticatedActiveUserOrNull() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
            || "anonymousUser".equals(authentication.getPrincipal())
            || authentication.getName() == null || authentication.getName().isBlank()) {
            return null;
        }
        return userRepository.findWithRolesAndOrganizationByEmailIgnoreCase(authentication.getName().trim().toLowerCase(Locale.ROOT))
            .filter(User::isActive)
            .orElse(null);
    }

    private void assertOwningBuyer(User buyer, Tender tender) {
        if (!isOwningBuyerOrg(buyer, tender)) {
            throw ApiException.forbidden("Only the owning buyer organization can modify or manage this tender");
        }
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

    private boolean hasAuthority(Authentication authentication, String authority) {
        return authentication.getAuthorities().stream()
            .map(GrantedAuthority::getAuthority)
            .anyMatch(authority::equals);
    }

    private void recordAudit(User actor, String action, Long tenderId, String details) {
        auditLogRepository.save(new AuditLog(actor, action, "Tender", String.valueOf(tenderId), details));
    }

    private TenderDtos.TenderSummaryResponse toSummaryResponse(Tender tender, Instant now) {
        boolean open = tender.getStatus() == TenderStatus.PUBLISHED
            && tender.getSubmissionDeadline() != null
            && tender.getSubmissionDeadline().isAfter(now);
        return new TenderDtos.TenderSummaryResponse(
            tender.getId(),
            tender.getTenderCode(),
            tender.getTitle(),
            tender.getDescription(),
            tender.getBuyerOrg() != null ? tender.getBuyerOrg().getId() : null,
            tender.getBuyerOrg() != null ? tender.getBuyerOrg().getName() : null,
            tender.getStatus(),
            tender.getSubmissionDeadline(),
            tender.getEstimatedBudget(),
            tender.getCreatedAt(),
            open
        );
    }

    private TenderDtos.TenderDetailResponse toDetailResponse(Tender tender, Instant now) {
        boolean open = tender.getStatus() == TenderStatus.PUBLISHED
            && tender.getSubmissionDeadline() != null
            && tender.getSubmissionDeadline().isAfter(now);
        return new TenderDtos.TenderDetailResponse(
            tender.getId(),
            tender.getTenderCode(),
            tender.getTitle(),
            tender.getDescription(),
            tender.getBuyerOrg() != null ? tender.getBuyerOrg().getId() : null,
            tender.getBuyerOrg() != null ? tender.getBuyerOrg().getName() : null,
            tender.getCreatedBy() != null ? tender.getCreatedBy().getId() : null,
            tender.getCreatedBy() != null ? tender.getCreatedBy().getFullName() : null,
            tender.getStatus(),
            tender.getSubmissionDeadline(),
            tender.getEstimatedBudget(),
            tender.getCreatedAt(),
            open
        );
    }
}
