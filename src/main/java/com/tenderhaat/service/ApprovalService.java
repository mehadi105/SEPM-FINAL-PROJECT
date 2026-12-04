package com.tenderhaat.service;

import com.tenderhaat.auth.SecurityRoles;
import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.ApprovalDecision;
import com.tenderhaat.domain.model.AuditLog;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidEvaluation;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.ContractAward;
import com.tenderhaat.domain.model.DecisionType;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.ApprovalDecisionRepository;
import com.tenderhaat.domain.repository.AuditLogRepository;
import com.tenderhaat.domain.repository.BidEvaluationRepository;
import com.tenderhaat.domain.repository.BidRepository;
import com.tenderhaat.domain.repository.ContractAwardRepository;
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.dto.ApprovalDtos;
import com.tenderhaat.dto.EvaluationDtos.DerivedEvaluationStage;
import com.tenderhaat.dto.EvaluationDtos.RankedBidView;
import com.tenderhaat.events.ContractAwardedEvent;
import com.tenderhaat.events.RecommendationSubmittedEvent;
import com.tenderhaat.events.TenderDecisionRecordedEvent;
import com.tenderhaat.pattern.ScoringCriteria;
import com.tenderhaat.pattern.TenderStateMachine;
import com.tenderhaat.service.ProcurementWorkflowSupport.RecommendationSnapshot;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ApprovalService {

    private final TenderRepository tenderRepository;
    private final BidRepository bidRepository;
    private final BidEvaluationRepository evaluationRepository;
    private final ApprovalDecisionRepository approvalDecisionRepository;
    private final ContractAwardRepository contractAwardRepository;
    private final AuditLogRepository auditLogRepository;
    private final TenderStateMachine stateMachine;
    private final ProcurementWorkflowSupport support;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    public ApprovalService(
        TenderRepository tenderRepository,
        BidRepository bidRepository,
        BidEvaluationRepository evaluationRepository,
        ApprovalDecisionRepository approvalDecisionRepository,
        ContractAwardRepository contractAwardRepository,
        AuditLogRepository auditLogRepository,
        TenderStateMachine stateMachine,
        ProcurementWorkflowSupport support,
        ApplicationEventPublisher eventPublisher,
        Clock clock
    ) {
        this.tenderRepository = tenderRepository;
        this.bidRepository = bidRepository;
        this.evaluationRepository = evaluationRepository;
        this.approvalDecisionRepository = approvalDecisionRepository;
        this.contractAwardRepository = contractAwardRepository;
        this.auditLogRepository = auditLogRepository;
        this.stateMachine = stateMachine;
        this.support = support;
        this.eventPublisher = eventPublisher;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public ApprovalDtos.RecommendationView recommendWinner(ApprovalDtos.RecommendRequest request) {
        User admin = support.requireActiveAdmin();
        Tender tender = tenderRepository.findLockedById(request.tenderId())
            .orElseThrow(() -> ApiException.notFound("Tender"));

        Instant now = clock.instant();
        support.assertClosedForMutation(tender, now);

        if (contractAwardRepository.existsByTenderId(tender.getId())) {
            throw ApiException.conflict("Tender has already been awarded");
        }
        if (support.findActiveRecommendation(tender.getId()).isPresent()) {
            throw ApiException.conflict("An award recommendation is already pending buyer approval");
        }

        List<Bid> activeBids = bidRepository.findOpenedBidsByTenderId(tender.getId()).stream()
            .filter(bid -> bid.getStatus() != BidStatus.WITHDRAWN)
            .toList();
        if (activeBids.isEmpty()) {
            throw ApiException.conflict("Cannot recommend an award when no active bids exist");
        }

        List<BidEvaluation> evaluations = evaluationRepository.findByTenderIdWithDetails(tender.getId());
        Set<Long> evaluatedBidIds = evaluations.stream()
            .map(e -> e.getBid().getId())
            .collect(Collectors.toSet());
        boolean allActiveBidsEvaluated = activeBids.stream()
            .allMatch(bid -> evaluatedBidIds.contains(bid.getId()));
        if (!allActiveBidsEvaluated) {
            throw ApiException.conflict("All non-withdrawn bids must be evaluated before recommending a winner");
        }

        ScoringCriteria criteria = ScoringCriteria.resolve(
            request.algorithm(),
            request.technicalWeight(),
            request.financialWeight(),
            request.minimumTechnicalScore()
        );
        List<RankedBidView> rankings = support.rankEvaluatedBids(activeBids, evaluations, criteria);
        List<RankedBidView> eligibleRankings = rankings.stream()
            .filter(RankedBidView::eligibleForAward)
            .toList();
        if (eligibleRankings.isEmpty()) {
            throw ApiException.conflict("No compliant qualified bids meet the scoring threshold");
        }

        RankedBidView targetRanked = rankings.stream()
            .filter(r -> r.bidId().equals(request.recommendedBidId()))
            .findFirst()
            .orElseThrow(() -> ApiException.notFound("Bid in tender"));

        if (!targetRanked.eligibleForAward()) {
            throw ApiException.conflict("Recommended bid is disqualified or below minimum eligibility threshold");
        }

        RankedBidView topRanked = eligibleRankings.getFirst();
        String comments = request.comments() == null ? "" : request.comments().trim();
        if (!topRanked.bidId().equals(targetRanked.bidId()) && comments.isBlank()) {
            throw ApiException.badRequest(
                "Written justification comments are required when deviating from the top-ranked compliant bid"
            );
        }

        String details = support.encodeRecommendationDetails(
            targetRanked.bidId(),
            criteria.algorithm(),
            targetRanked.totalScore(),
            comments
        );
        AuditLog savedLog = auditLogRepository.saveAndFlush(new AuditLog(
            admin,
            ProcurementWorkflowSupport.ACTION_RECOMMENDATION_SUBMITTED,
            ProcurementWorkflowSupport.ENTITY_TENDER,
            String.valueOf(tender.getId()),
            details
        ));

        eventPublisher.publishEvent(new RecommendationSubmittedEvent(
            tender.getId(),
            tender.getTenderCode(),
            targetRanked.bidId(),
            tender.getBuyerOrg().getId(),
            targetRanked.supplierOrgName(),
            targetRanked.bidAmount(),
            criteria.algorithm(),
            targetRanked.totalScore(),
            comments.isBlank() ? null : comments,
            now
        ));

        return new ApprovalDtos.RecommendationView(
            tender.getId(),
            tender.getTenderCode(),
            targetRanked.bidId(),
            targetRanked.supplierOrgId(),
            targetRanked.supplierOrgName(),
            targetRanked.bidAmount(),
            criteria.algorithm(),
            targetRanked.totalScore(),
            comments.isBlank() ? null : comments,
            admin.getFullName(),
            savedLog.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<ApprovalDtos.PendingApprovalSummary> listPendingApprovalsForBuyer() {
        User buyer = support.requireActiveBuyerUser();
        List<Tender> orgTenders = tenderRepository.findByBuyerOrgIdOrderByCreatedAtDesc(buyer.getOrganization().getId());
        List<ApprovalDtos.PendingApprovalSummary> pending = new ArrayList<>();

        for (Tender tender : orgTenders) {
            if (tender.getStatus() != TenderStatus.CLOSED || contractAwardRepository.existsByTenderId(tender.getId())) {
                continue;
            }
            Optional<RecommendationSnapshot> snapshotOpt = support.findActiveRecommendation(tender.getId());
            if (snapshotOpt.isEmpty()) {
                continue;
            }
            RecommendationSnapshot snapshot = snapshotOpt.get();
            bidRepository.findWithDetailsById(snapshot.recommendedBidId()).ifPresent(bid ->
                pending.add(new ApprovalDtos.PendingApprovalSummary(
                    tender.getId(),
                    tender.getTenderCode(),
                    tender.getTitle(),
                    bid.getId(),
                    bid.getSupplierOrg() != null ? bid.getSupplierOrg().getName() : null,
                    bid.getAmount(),
                    snapshot.algorithm(),
                    snapshot.compositeScore(),
                    snapshot.comments(),
                    snapshot.recommendedAt()
                ))
            );
        }
        return pending;
    }

    @Transactional(readOnly = true)
    public ApprovalDtos.ApprovalStatusResponse getApprovalStatus(Long tenderId) {
        User caller = support.requireAuthenticatedActiveUser();
        Tender tender = tenderRepository.findWithDetailsById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        support.assertBuyerOrAdminCanInspectTender(caller, tender);

        Optional<RecommendationSnapshot> activeSnapshot = support.findActiveRecommendation(tenderId);
        List<ApprovalDecision> decisions = approvalDecisionRepository.findByTenderIdOrderByDecidedAtDesc(tenderId);
        Optional<ContractAward> awardOpt = contractAwardRepository.findWithDetailsByTenderId(tenderId);
        boolean hasEvaluation = evaluationRepository.countByBidTenderId(tenderId) > 0;

        DerivedEvaluationStage stage = support.deriveProgressStage(
            tender,
            hasEvaluation,
            activeSnapshot,
            !decisions.isEmpty()
        );

        ApprovalDtos.RecommendationView activeView = activeSnapshot
            .flatMap(snap -> bidRepository.findWithDetailsById(snap.recommendedBidId())
                .map(bid -> new ApprovalDtos.RecommendationView(
                    tender.getId(),
                    tender.getTenderCode(),
                    bid.getId(),
                    bid.getSupplierOrg() != null ? bid.getSupplierOrg().getId() : null,
                    bid.getSupplierOrg() != null ? bid.getSupplierOrg().getName() : null,
                    bid.getAmount(),
                    snap.algorithm(),
                    snap.compositeScore(),
                    snap.comments(),
                    snap.recommendedBy(),
                    snap.recommendedAt()
                )))
            .orElse(null);

        return new ApprovalDtos.ApprovalStatusResponse(
            tender.getId(),
            tender.getTenderCode(),
            tender.getStatus(),
            stage,
            activeView,
            decisions.stream().map(this::toDecisionView).toList(),
            awardOpt.map(this::toAwardResponse).orElse(null)
        );
    }

    @Transactional
    public ApprovalDtos.ApprovalOutcomeResponse approveRecommendation(
        Long tenderId,
        ApprovalDtos.ApproveRequest request
    ) {
        User buyer = support.requireActiveBuyerUser();
        Tender tender = tenderRepository.findLockedById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        support.assertOwningBuyer(buyer, tender);

        if (contractAwardRepository.existsByTenderId(tenderId)) {
            throw ApiException.conflict("Tender already has a contract award");
        }
        if (tender.getStatus() != TenderStatus.CLOSED) {
            throw ApiException.conflict("Only CLOSED tenders with a pending recommendation can be approved");
        }

        RecommendationSnapshot recommendation = support.findActiveRecommendation(tenderId)
            .orElseThrow(() -> ApiException.conflict("No pending recommendation exists for this tender"));

        Bid winningBid = bidRepository.findWithDetailsById(recommendation.recommendedBidId())
            .orElseThrow(() -> ApiException.notFound("Recommended bid"));
        if (!tender.getId().equals(winningBid.getTender().getId())) {
            throw ApiException.conflict("Recommended bid does not belong to target tender");
        }
        if (winningBid.getStatus() != BidStatus.QUALIFIED) {
            throw ApiException.conflict("Recommended bid is no longer in QUALIFIED status");
        }

        stateMachine.award(tender);
        tenderRepository.saveAndFlush(tender);

        List<Bid> tenderBids = bidRepository.findOpenedBidsByTenderId(tenderId);
        for (Bid bid : tenderBids) {
            if (bid.getId().equals(winningBid.getId())) {
                bid.setStatus(BidStatus.AWARDED);
            } else if (bid.getStatus() == BidStatus.SUBMITTED
                || bid.getStatus() == BidStatus.UNDER_EVALUATION
                || bid.getStatus() == BidStatus.QUALIFIED) {
                bid.setStatus(BidStatus.REJECTED);
            }
        }
        bidRepository.saveAll(tenderBids);

        String comments = request != null && request.comments() != null && !request.comments().isBlank()
            ? request.comments().trim()
            : "Approved recommended award";
        ApprovalDecision savedDecision = approvalDecisionRepository.saveAndFlush(
            new ApprovalDecision(tender, buyer, DecisionType.APPROVED, comments)
        );

        ContractAward savedAward = contractAwardRepository.saveAndFlush(
            new ContractAward(tender, winningBid, buyer, winningBid.getAmount())
        );

        auditLogRepository.saveAndFlush(new AuditLog(
            buyer,
            ProcurementWorkflowSupport.ACTION_APPROVAL_APPROVED,
            ProcurementWorkflowSupport.ENTITY_TENDER,
            String.valueOf(tenderId),
            "Approved bid #" + winningBid.getId() + " and issued award #" + savedAward.getId()
                + " (" + comments + ")"
        ));

        Instant now = clock.instant();
        eventPublisher.publishEvent(new TenderDecisionRecordedEvent(
            tender.getId(),
            tender.getTenderCode(),
            tender.getBuyerOrg().getId(),
            DecisionType.APPROVED,
            buyer.getId(),
            comments,
            now
        ));
        eventPublisher.publishEvent(new ContractAwardedEvent(
            savedAward.getId(),
            tender.getId(),
            tender.getTenderCode(),
            winningBid.getId(),
            tender.getBuyerOrg().getId(),
            winningBid.getSupplierOrg().getId(),
            winningBid.getSupplierOrg().getName(),
            savedAward.getAwardAmount(),
            now
        ));

        return new ApprovalDtos.ApprovalOutcomeResponse(
            toDecisionView(savedDecision),
            toAwardResponse(savedAward),
            tender.getStatus(),
            DerivedEvaluationStage.AWARDED
        );
    }

    @Transactional
    public ApprovalDtos.ApprovalOutcomeResponse rejectRecommendation(
        Long tenderId,
        ApprovalDtos.RejectRequest request
    ) {
        User buyer = support.requireActiveBuyerUser();
        Tender tender = tenderRepository.findLockedById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        support.assertOwningBuyer(buyer, tender);

        if (contractAwardRepository.existsByTenderId(tenderId)) {
            throw ApiException.conflict("Tender already has a contract award");
        }
        if (tender.getStatus() != TenderStatus.CLOSED) {
            throw ApiException.conflict("Only CLOSED tenders with a pending recommendation can be rejected");
        }

        support.findActiveRecommendation(tenderId)
            .orElseThrow(() -> ApiException.conflict("No pending recommendation exists for this tender"));

        DecisionType decisionType = request.decision() == null ? DecisionType.RETURNED : request.decision();
        if (decisionType == DecisionType.APPROVED) {
            throw ApiException.badRequest("Use the approve endpoint to approve a recommendation");
        }
        String comments = request.comments().trim();

        ApprovalDecision savedDecision = approvalDecisionRepository.saveAndFlush(
            new ApprovalDecision(tender, buyer, decisionType, comments)
        );

        String auditAction = decisionType == DecisionType.REJECTED
            ? ProcurementWorkflowSupport.ACTION_APPROVAL_REJECTED
            : ProcurementWorkflowSupport.ACTION_APPROVAL_RETURNED;
        auditLogRepository.saveAndFlush(new AuditLog(
            buyer,
            auditAction,
            ProcurementWorkflowSupport.ENTITY_TENDER,
            String.valueOf(tenderId),
            "Buyer " + decisionType.name().toLowerCase() + " recommendation: " + comments
        ));

        eventPublisher.publishEvent(new TenderDecisionRecordedEvent(
            tender.getId(),
            tender.getTenderCode(),
            tender.getBuyerOrg().getId(),
            decisionType,
            buyer.getId(),
            comments,
            clock.instant()
        ));

        return new ApprovalDtos.ApprovalOutcomeResponse(
            toDecisionView(savedDecision),
            null,
            tender.getStatus(),
            DerivedEvaluationStage.EVALUATING
        );
    }

    @Transactional(readOnly = true)
    public ApprovalDtos.AwardResponse getAwardByTenderId(Long tenderId) {
        support.requireAuthenticatedActiveUser();
        ContractAward award = contractAwardRepository.findWithDetailsByTenderId(tenderId)
            .orElseThrow(() -> ApiException.notFound("Contract award"));
        return toAwardResponse(award);
    }

    @Transactional(readOnly = true)
    public List<ApprovalDtos.AwardResponse> listAwardsForCurrentUser() {
        User caller = support.requireAuthenticatedActiveUser();
        if (support.hasRole(caller, SecurityRoles.ADMIN)) {
            return contractAwardRepository.findAll().stream()
                .map(award -> contractAwardRepository.findWithDetailsByTenderId(award.getTender().getId())
                    .orElse(award))
                .map(this::toAwardResponse)
                .toList();
        }
        if (caller.getOrganization() == null) {
            return List.of();
        }
        return contractAwardRepository.findAllByOrganizationId(caller.getOrganization().getId()).stream()
            .map(this::toAwardResponse)
            .toList();
    }

    @Transactional(readOnly = true)
    public List<ApprovalDtos.AuditEventView> listAuditEventsForTender(Long tenderId) {
        User caller = support.requireAuthenticatedActiveUser();
        Tender tender = tenderRepository.findWithDetailsById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        support.assertBuyerOrAdminCanInspectTender(caller, tender);

        return auditLogRepository.findByEntityTypeAndEntityIdOrderByIdDesc(
            ProcurementWorkflowSupport.ENTITY_TENDER,
            String.valueOf(tenderId)
        ).stream().map(log -> new ApprovalDtos.AuditEventView(
            log.getId(),
            log.getAction(),
            log.getEntityType(),
            log.getEntityId(),
            log.getActorUser() != null ? log.getActorUser().getFullName() : "System",
            log.getDetails(),
            log.getCreatedAt()
        )).toList();
    }

    private ApprovalDtos.ApprovalDecisionView toDecisionView(ApprovalDecision decision) {
        return new ApprovalDtos.ApprovalDecisionView(
            decision.getId(),
            decision.getTender().getId(),
            decision.getApprover().getId(),
            decision.getApprover().getFullName(),
            decision.getDecision(),
            decision.getComments(),
            decision.getDecidedAt()
        );
    }

    private ApprovalDtos.AwardResponse toAwardResponse(ContractAward award) {
        Tender tender = award.getTender();
        Bid winningBid = award.getWinningBid();
        return new ApprovalDtos.AwardResponse(
            award.getId(),
            tender.getId(),
            tender.getTenderCode(),
            tender.getTitle(),
            tender.getBuyerOrg() != null ? tender.getBuyerOrg().getId() : null,
            tender.getBuyerOrg() != null ? tender.getBuyerOrg().getName() : null,
            winningBid.getId(),
            winningBid.getSupplierOrg() != null ? winningBid.getSupplierOrg().getId() : null,
            winningBid.getSupplierOrg() != null ? winningBid.getSupplierOrg().getName() : null,
            award.getAwardAmount(),
            award.getAwardedBy() != null ? award.getAwardedBy().getId() : null,
            award.getAwardedBy() != null ? award.getAwardedBy().getFullName() : null,
            award.getAwardedAt()
        );
    }
}
