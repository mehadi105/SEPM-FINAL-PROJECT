package com.tenderhaat.service;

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
import com.tenderhaat.domain.repository.AuditLogRepository;
import com.tenderhaat.domain.repository.UserRepository;
import com.tenderhaat.dto.EvaluationDtos.DerivedEvaluationStage;
import com.tenderhaat.dto.EvaluationDtos.RankedBidView;
import com.tenderhaat.pattern.BidScoreInput;
import com.tenderhaat.pattern.ScoringAlgorithm;
import com.tenderhaat.pattern.ScoringCriteria;
import com.tenderhaat.pattern.ScoringStrategy;
import com.tenderhaat.pattern.ScoringStrategyFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Shared security, workflow-progress, recommendation-parsing, and ranking helpers
 * used across EvaluationService and ApprovalService.
 */
@Component
public class ProcurementWorkflowSupport {

    public static final String ENTITY_TENDER = "Tender";
    public static final String ACTION_RECOMMENDATION_SUBMITTED = "RECOMMENDATION_SUBMITTED";
    public static final String ACTION_APPROVAL_APPROVED = "APPROVAL_APPROVED";
    public static final String ACTION_APPROVAL_REJECTED = "APPROVAL_REJECTED";
    public static final String ACTION_APPROVAL_RETURNED = "APPROVAL_RETURNED";

    private static final Set<String> WORKFLOW_DECISION_ACTIONS = Set.of(
        ACTION_RECOMMENDATION_SUBMITTED,
        ACTION_APPROVAL_APPROVED,
        ACTION_APPROVAL_REJECTED,
        ACTION_APPROVAL_RETURNED
    );

    private final UserRepository userRepository;
    private final AuditLogRepository auditLogRepository;
    private final ScoringStrategyFactory strategyFactory;

    public ProcurementWorkflowSupport(
        UserRepository userRepository,
        AuditLogRepository auditLogRepository,
        ScoringStrategyFactory strategyFactory
    ) {
        this.userRepository = userRepository;
        this.auditLogRepository = auditLogRepository;
        this.strategyFactory = strategyFactory;
    }

    public record RecommendationSnapshot(
        Long recommendedBidId,
        ScoringAlgorithm algorithm,
        BigDecimal compositeScore,
        String comments,
        String recommendedBy,
        Instant recommendedAt
    ) {}

    public User requireAuthenticatedActiveUser() {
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

    public User requireActiveAdmin() {
        User user = requireAuthenticatedActiveUser();
        if (!hasRole(user, SecurityRoles.ADMIN)) {
            throw ApiException.forbidden("Admin role is required for tender evaluation and recommendation");
        }
        return user;
    }

    public User requireActiveBuyerUser() {
        User user = requireAuthenticatedActiveUser();
        if (!hasRole(user, SecurityRoles.BUYER)) {
            throw ApiException.forbidden("Buyer role is required for award approval decisions");
        }
        Organization org = user.getOrganization();
        if (org == null || (org.getOrgType() != OrgType.BUYER && org.getOrgType() != OrgType.BOTH)) {
            throw ApiException.forbidden("Buyer organization membership is required");
        }
        return user;
    }

    public void assertOwningBuyer(User buyer, Tender tender) {
        if (!isOwningBuyerOrg(buyer, tender)) {
            throw ApiException.forbidden("Only the owning buyer organization can act on this tender");
        }
    }

    public void assertBuyerOrAdminCanInspectTender(User caller, Tender tender) {
        boolean isAdmin = hasRole(caller, SecurityRoles.ADMIN);
        boolean isOwningBuyer = hasRole(caller, SecurityRoles.BUYER) && isOwningBuyerOrg(caller, tender);
        if (!isAdmin && !isOwningBuyer) {
            throw ApiException.forbidden("Only the owning buyer organization or an evaluation admin can access this tender");
        }
    }

    public void assertBuyerOrAdminCanInspectClosedTender(User caller, Tender tender, Instant now) {
        assertBuyerOrAdminCanInspectTender(caller, tender);
        boolean closedOrAwarded = tender.getStatus() == TenderStatus.CLOSED
            || tender.getStatus() == TenderStatus.AWARDED;
        boolean deadlinePassed = tender.getSubmissionDeadline() != null
            && !now.isBefore(tender.getSubmissionDeadline());
        if (!closedOrAwarded || !deadlinePassed) {
            throw ApiException.forbidden(
                "Evaluations and bid scores are inaccessible before submission deadline and tender closure"
            );
        }
    }

    public void assertClosedForMutation(Tender tender, Instant now) {
        if (tender.getStatus() != TenderStatus.CLOSED) {
            throw ApiException.conflict(
                "Operation requires tender in CLOSED state (current: " + tender.getStatus() + ")"
            );
        }
        if (tender.getSubmissionDeadline() == null || now.isBefore(tender.getSubmissionDeadline())) {
            throw ApiException.conflict("Tender cannot be evaluated before its submission deadline");
        }
    }

    public boolean hasRole(User user, String roleName) {
        return user.getRoles().stream()
            .map(Role::getName)
            .anyMatch(name -> roleName.equalsIgnoreCase(name));
    }

    public boolean isOwningBuyerOrg(User user, Tender tender) {
        return user.getOrganization() != null
            && tender.getBuyerOrg() != null
            && user.getOrganization().getId() != null
            && user.getOrganization().getId().equals(tender.getBuyerOrg().getId());
    }

    public String encodeRecommendationDetails(
        Long bidId,
        ScoringAlgorithm algorithm,
        BigDecimal compositeScore,
        String comments
    ) {
        String cleanComments = comments == null ? "" : comments.trim();
        return "bidId=" + bidId
            + ";algorithm=" + algorithm.name()
            + ";score=" + compositeScore.toPlainString()
            + ";comments=" + cleanComments;
    }

    public Optional<RecommendationSnapshot> findActiveRecommendation(Long tenderId) {
        List<AuditLog> logs = auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc(
            ENTITY_TENDER,
            String.valueOf(tenderId)
        );
        for (AuditLog log : logs) {
            if (!WORKFLOW_DECISION_ACTIONS.contains(log.getAction())) {
                continue;
            }
            if (ACTION_RECOMMENDATION_SUBMITTED.equals(log.getAction())) {
                return Optional.of(parseRecommendationLog(log));
            }
            return Optional.empty();
        }
        return Optional.empty();
    }

    public DerivedEvaluationStage deriveProgressStage(
        Tender tender,
        boolean hasAnyEvaluation,
        Optional<RecommendationSnapshot> activeRecommendation,
        boolean hasApprovalDecisionHistory
    ) {
        return switch (tender.getStatus()) {
            case DRAFT -> DerivedEvaluationStage.DRAFT;
            case PUBLISHED -> DerivedEvaluationStage.PUBLISHED;
            case CANCELLED -> DerivedEvaluationStage.CANCELLED;
            case AWARDED -> DerivedEvaluationStage.AWARDED;
            case CLOSED -> {
                if (activeRecommendation.isPresent()) {
                    yield DerivedEvaluationStage.PENDING_APPROVAL;
                }
                if (hasAnyEvaluation || hasApprovalDecisionHistory) {
                    yield DerivedEvaluationStage.EVALUATING;
                }
                yield DerivedEvaluationStage.PENDING_EVALUATION;
            }
        };
    }

    public List<RankedBidView> rankEvaluatedBids(
        List<Bid> activeBids,
        List<BidEvaluation> evaluations,
        ScoringCriteria criteria
    ) {
        ScoringStrategy strategy = strategyFactory.resolve(criteria.algorithm());
        Map<Long, List<BidEvaluation>> evalsByBid = new LinkedHashMap<>();
        for (BidEvaluation eval : evaluations) {
            evalsByBid.computeIfAbsent(eval.getBid().getId(), ignored -> new ArrayList<>()).add(eval);
        }

        List<BidScoreInput> inputs = new ArrayList<>();
        Map<Long, Integer> evalCounts = new LinkedHashMap<>();
        for (Bid bid : activeBids) {
            List<BidEvaluation> bidEvals = evalsByBid.get(bid.getId());
            if (bidEvals == null || bidEvals.isEmpty()) {
                continue;
            }
            BigDecimal avgTech = average(bidEvals.stream().map(BidEvaluation::getTechnicalScore).toList());
            BigDecimal avgFin = average(bidEvals.stream().map(BidEvaluation::getFinancialScore).toList());
            boolean qualified = bid.getStatus() == BidStatus.QUALIFIED || bid.getStatus() == BidStatus.AWARDED;
            inputs.add(new BidScoreInput(bid, avgTech, avgFin, qualified));
            evalCounts.put(bid.getId(), bidEvals.size());
        }

        List<BidScoreInput> compliantPool = inputs.stream()
            .filter(input -> strategy.isEligible(input, criteria))
            .toList();

        record ScoredEntry(
            Bid bid,
            BigDecimal technicalScore,
            BigDecimal financialScore,
            BigDecimal totalScore,
            boolean eligible,
            int evaluationCount
        ) {}

        List<ScoredEntry> entries = new ArrayList<>();
        for (BidScoreInput input : inputs) {
            boolean eligible = strategy.isEligible(input, criteria);
            BigDecimal total = strategy.computeScore(input, compliantPool, criteria);
            entries.add(new ScoredEntry(
                input.bid(),
                input.technicalScore(),
                input.financialScore(),
                total,
                eligible,
                evalCounts.getOrDefault(input.bid().getId(), 0)
            ));
        }

        entries.sort(Comparator
            .comparing(ScoredEntry::eligible).reversed()
            .thenComparing(ScoredEntry::totalScore, Comparator.reverseOrder())
            .thenComparing(entry -> entry.bid().getAmount(), Comparator.naturalOrder())
            .thenComparing(ScoredEntry::technicalScore, Comparator.reverseOrder())
            .thenComparing(entry -> entry.bid().getSubmittedAt(), Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(entry -> entry.bid().getId(), Comparator.naturalOrder())
        );

        List<RankedBidView> ranked = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            ScoredEntry entry = entries.get(i);
            Bid bid = entry.bid();
            ranked.add(new RankedBidView(
                i + 1,
                bid.getId(),
                bid.getSupplierOrg() != null ? bid.getSupplierOrg().getId() : null,
                bid.getSupplierOrg() != null ? bid.getSupplierOrg().getName() : null,
                bid.getAmount(),
                bid.getStatus(),
                entry.technicalScore(),
                entry.financialScore(),
                entry.totalScore(),
                entry.eligible(),
                entry.evaluationCount(),
                bid.getSubmittedAt()
            ));
        }
        return ranked;
    }

    private BigDecimal average(List<BigDecimal> values) {
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal v : values) {
            sum = sum.add(v);
        }
        return sum.divide(BigDecimal.valueOf(values.size()), 2, RoundingMode.HALF_UP);
    }

    private RecommendationSnapshot parseRecommendationLog(AuditLog log) {
        String details = log.getDetails() == null ? "" : log.getDetails();
        String commentsMarker = ";comments=";
        int commentsIdx = details.indexOf(commentsMarker);
        String header = commentsIdx >= 0 ? details.substring(0, commentsIdx) : details;
        String comments = commentsIdx >= 0 ? details.substring(commentsIdx + commentsMarker.length()) : "";

        Long bidId = null;
        ScoringAlgorithm algorithm = ScoringAlgorithm.WEIGHTED_SCORE;
        BigDecimal score = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        for (String part : header.split(";")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = part.substring(0, eq);
            String val = part.substring(eq + 1);
            switch (key) {
                case "bidId" -> bidId = Long.parseLong(val);
                case "algorithm" -> algorithm = ScoringAlgorithm.valueOf(val);
                case "score" -> score = new BigDecimal(val);
                default -> { }
            }
        }
        if (bidId == null) {
            throw new IllegalStateException("Malformed recommendation audit entry #" + log.getId());
        }
        String recommendedBy = log.getActorUser() != null ? log.getActorUser().getFullName() : "Evaluation Admin";
        return new RecommendationSnapshot(
            bidId,
            algorithm,
            score,
            comments.isBlank() ? null : comments,
            recommendedBy,
            log.getCreatedAt()
        );
    }
}
