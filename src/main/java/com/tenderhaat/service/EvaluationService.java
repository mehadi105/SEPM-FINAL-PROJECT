package com.tenderhaat.service;

import com.tenderhaat.common.ApiException;
import com.tenderhaat.domain.model.AuditLog;
import com.tenderhaat.domain.model.Bid;
import com.tenderhaat.domain.model.BidEvaluation;
import com.tenderhaat.domain.model.BidStatus;
import com.tenderhaat.domain.model.Tender;
import com.tenderhaat.domain.model.User;
import com.tenderhaat.domain.repository.ApprovalDecisionRepository;
import com.tenderhaat.domain.repository.AuditLogRepository;
import com.tenderhaat.domain.repository.BidEvaluationRepository;
import com.tenderhaat.domain.repository.BidRepository;
import com.tenderhaat.domain.repository.ContractAwardRepository;
import com.tenderhaat.domain.repository.TenderRepository;
import com.tenderhaat.dto.EvaluationDtos;
import com.tenderhaat.dto.EvaluationDtos.DerivedEvaluationStage;
import com.tenderhaat.dto.EvaluationDtos.RankedBidView;
import com.tenderhaat.pattern.ScoringAlgorithm;
import com.tenderhaat.pattern.ScoringCriteria;
import com.tenderhaat.service.ProcurementWorkflowSupport.RecommendationSnapshot;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Service
public class EvaluationService {

    private final BidEvaluationRepository evaluationRepository;
    private final BidRepository bidRepository;
    private final TenderRepository tenderRepository;
    private final ApprovalDecisionRepository approvalDecisionRepository;
    private final ContractAwardRepository contractAwardRepository;
    private final AuditLogRepository auditLogRepository;
    private final ProcurementWorkflowSupport support;
    private final Clock clock;

    public EvaluationService(
        BidEvaluationRepository evaluationRepository,
        BidRepository bidRepository,
        TenderRepository tenderRepository,
        ApprovalDecisionRepository approvalDecisionRepository,
        ContractAwardRepository contractAwardRepository,
        AuditLogRepository auditLogRepository,
        ProcurementWorkflowSupport support,
        Clock clock
    ) {
        this.evaluationRepository = evaluationRepository;
        this.bidRepository = bidRepository;
        this.tenderRepository = tenderRepository;
        this.approvalDecisionRepository = approvalDecisionRepository;
        this.contractAwardRepository = contractAwardRepository;
        this.auditLogRepository = auditLogRepository;
        this.support = support;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    @Transactional
    public EvaluationDtos.EvaluationResponse createEvaluation(EvaluationDtos.CreateEvaluationRequest request) {
        User admin = support.requireActiveAdmin();
        Bid bid = bidRepository.findWithDetailsById(request.bidId())
            .orElseThrow(() -> ApiException.notFound("Bid"));
        Tender tender = tenderRepository.findLockedById(bid.getTender().getId())
            .orElseThrow(() -> ApiException.notFound("Tender"));

        support.assertClosedForMutation(tender, clock.instant());
        assertMutableEvaluationState(tender, bid);

        if (evaluationRepository.existsByBidIdAndEvaluatorId(bid.getId(), admin.getId())) {
            throw ApiException.conflict("You have already evaluated this bid; update the existing evaluation instead");
        }

        BigDecimal tech = scaleScore(request.technicalScore());
        BigDecimal fin = scaleScore(request.financialScore());
        String remarks = trimToNull(request.remarks());

        BidEvaluation evaluation = new BidEvaluation(bid, admin, tech, fin, remarks);
        bid.setStatus(Boolean.TRUE.equals(request.qualified()) ? BidStatus.QUALIFIED : BidStatus.DISQUALIFIED);
        bidRepository.save(bid);

        BidEvaluation saved = evaluationRepository.saveAndFlush(evaluation);
        auditLogRepository.save(new AuditLog(
            admin,
            "EVALUATION_CREATED",
            ProcurementWorkflowSupport.ENTITY_TENDER,
            String.valueOf(tender.getId()),
            "Evaluated bid #" + bid.getId() + " (tech=" + tech + ", fin=" + fin + ", status=" + bid.getStatus() + ")"
        ));
        return toResponse(saved);
    }

    @Transactional
    public EvaluationDtos.EvaluationResponse updateEvaluation(
        Long evaluationId,
        EvaluationDtos.UpdateEvaluationRequest request
    ) {
        User admin = support.requireActiveAdmin();
        BidEvaluation evaluation = evaluationRepository.findWithDetailsById(evaluationId)
            .orElseThrow(() -> ApiException.notFound("Bid evaluation"));
        Bid bid = evaluation.getBid();
        Tender tender = tenderRepository.findLockedById(bid.getTender().getId())
            .orElseThrow(() -> ApiException.notFound("Tender"));

        support.assertClosedForMutation(tender, clock.instant());
        assertMutableEvaluationState(tender, bid);

        BigDecimal oldTech = evaluation.getTechnicalScore();
        BigDecimal oldFin = evaluation.getFinancialScore();
        BidStatus oldBidStatus = bid.getStatus();

        BigDecimal newTech = scaleScore(request.technicalScore());
        BigDecimal newFin = scaleScore(request.financialScore());
        evaluation.setTechnicalScore(newTech);
        evaluation.setFinancialScore(newFin);
        evaluation.setRemarks(trimToNull(request.remarks()));
        bid.setStatus(Boolean.TRUE.equals(request.qualified()) ? BidStatus.QUALIFIED : BidStatus.DISQUALIFIED);

        bidRepository.save(bid);
        BidEvaluation saved = evaluationRepository.saveAndFlush(evaluation);
        auditLogRepository.save(new AuditLog(
            admin,
            "EVALUATION_UPDATED",
            ProcurementWorkflowSupport.ENTITY_TENDER,
            String.valueOf(tender.getId()),
            "Updated evaluation #" + evaluationId + " for bid #" + bid.getId()
                + " [tech: " + oldTech + "->" + newTech
                + ", fin: " + oldFin + "->" + newFin
                + ", status: " + oldBidStatus + "->" + bid.getStatus() + "]"
        ));
        return toResponse(saved);
    }

    @Transactional
    public void deleteEvaluation(Long evaluationId) {
        User admin = support.requireActiveAdmin();
        BidEvaluation evaluation = evaluationRepository.findWithDetailsById(evaluationId)
            .orElseThrow(() -> ApiException.notFound("Bid evaluation"));
        Bid bid = evaluation.getBid();
        Tender tender = tenderRepository.findLockedById(bid.getTender().getId())
            .orElseThrow(() -> ApiException.notFound("Tender"));

        support.assertClosedForMutation(tender, clock.instant());
        assertMutableEvaluationState(tender, bid);

        evaluationRepository.delete(evaluation);
        evaluationRepository.flush();

        if (evaluationRepository.findByBidId(bid.getId()).isEmpty()
            && bid.getStatus() != BidStatus.WITHDRAWN
            && bid.getStatus() != BidStatus.AWARDED) {
            bid.setStatus(BidStatus.SUBMITTED);
            bidRepository.saveAndFlush(bid);
        }

        auditLogRepository.save(new AuditLog(
            admin,
            "EVALUATION_DELETED",
            ProcurementWorkflowSupport.ENTITY_TENDER,
            String.valueOf(tender.getId()),
            "Deleted evaluation #" + evaluationId + " for bid #" + bid.getId()
        ));
    }

    @Transactional(readOnly = true)
    public EvaluationDtos.EvaluationResponse getEvaluation(Long evaluationId) {
        User caller = support.requireAuthenticatedActiveUser();
        BidEvaluation evaluation = evaluationRepository.findWithDetailsById(evaluationId)
            .orElseThrow(() -> ApiException.notFound("Bid evaluation"));
        support.assertBuyerOrAdminCanInspectClosedTender(caller, evaluation.getBid().getTender(), clock.instant());
        return toResponse(evaluation);
    }

    @Transactional(readOnly = true)
    public List<EvaluationDtos.EvaluationResponse> listEvaluationsForTender(Long tenderId) {
        User caller = support.requireAuthenticatedActiveUser();
        Tender tender = tenderRepository.findWithDetailsById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        support.assertBuyerOrAdminCanInspectClosedTender(caller, tender, clock.instant());
        return evaluationRepository.findByTenderIdWithDetails(tenderId).stream()
            .map(this::toResponse)
            .toList();
    }

    @Transactional(readOnly = true)
    public EvaluationDtos.TenderRankingResponse rankTenderBids(
        Long tenderId,
        ScoringAlgorithm algorithm,
        BigDecimal technicalWeight,
        BigDecimal financialWeight,
        BigDecimal minimumTechnicalScore
    ) {
        User caller = support.requireAuthenticatedActiveUser();
        Tender tender = tenderRepository.findWithDetailsById(tenderId)
            .orElseThrow(() -> ApiException.notFound("Tender"));
        Instant now = clock.instant();
        support.assertBuyerOrAdminCanInspectClosedTender(caller, tender, now);

        ScoringCriteria criteria = ScoringCriteria.resolve(
            algorithm,
            technicalWeight,
            financialWeight,
            minimumTechnicalScore
        );

        List<Bid> activeBids = bidRepository.findOpenedBidsByTenderId(tenderId).stream()
            .filter(bid -> bid.getStatus() != BidStatus.WITHDRAWN)
            .toList();
        List<BidEvaluation> evaluations = evaluationRepository.findByTenderIdWithDetails(tenderId);

        List<RankedBidView> rankings = support.rankEvaluatedBids(activeBids, evaluations, criteria);
        Optional<RecommendationSnapshot> activeRecommendation = support.findActiveRecommendation(tenderId);
        boolean hasApprovalHistory = !approvalDecisionRepository.findByTenderIdOrderByDecidedAtDesc(tenderId).isEmpty();
        DerivedEvaluationStage stage = support.deriveProgressStage(
            tender,
            !evaluations.isEmpty(),
            activeRecommendation,
            hasApprovalHistory
        );

        int evaluatedBidCount = (int) evaluations.stream().map(e -> e.getBid().getId()).distinct().count();
        int qualifiedBidCount = (int) activeBids.stream()
            .filter(b -> b.getStatus() == BidStatus.QUALIFIED || b.getStatus() == BidStatus.AWARDED)
            .count();

        return new EvaluationDtos.TenderRankingResponse(
            tender.getId(),
            tender.getTenderCode(),
            tender.getStatus(),
            stage,
            criteria.algorithm(),
            criteria.technicalWeight(),
            criteria.financialWeight(),
            criteria.minimumTechnicalScore(),
            activeBids.size(),
            evaluatedBidCount,
            qualifiedBidCount,
            activeRecommendation.map(RecommendationSnapshot::recommendedBidId).orElse(null),
            rankings
        );
    }

    private void assertMutableEvaluationState(Tender tender, Bid bid) {
        if (contractAwardRepository.existsByTenderId(tender.getId())) {
            throw ApiException.conflict("Tender has already been awarded; evaluations are locked");
        }
        if (support.findActiveRecommendation(tender.getId()).isPresent()) {
            throw ApiException.conflict(
                "Evaluations are locked while an award recommendation is pending buyer approval"
            );
        }
        if (bid.getStatus() == BidStatus.WITHDRAWN) {
            throw ApiException.conflict("Withdrawn bids cannot be evaluated");
        }
        if (bid.getStatus() == BidStatus.AWARDED) {
            throw ApiException.conflict("Awarded bids cannot be re-evaluated");
        }
    }

    private BigDecimal scaleScore(BigDecimal score) {
        return score.setScale(2, RoundingMode.HALF_UP);
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private EvaluationDtos.EvaluationResponse toResponse(BidEvaluation evaluation) {
        Bid bid = evaluation.getBid();
        return new EvaluationDtos.EvaluationResponse(
            evaluation.getId(),
            bid.getTender() != null ? bid.getTender().getId() : null,
            bid.getId(),
            bid.getSupplierOrg() != null ? bid.getSupplierOrg().getId() : null,
            bid.getSupplierOrg() != null ? bid.getSupplierOrg().getName() : null,
            evaluation.getEvaluator() != null ? evaluation.getEvaluator().getId() : null,
            evaluation.getEvaluator() != null ? evaluation.getEvaluator().getFullName() : null,
            evaluation.getTechnicalScore(),
            evaluation.getFinancialScore(),
            bid.getStatus(),
            evaluation.getRemarks(),
            evaluation.getEvaluatedAt()
        );
    }
}
