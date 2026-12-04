package com.tenderhaat.controller;

import com.tenderhaat.dto.EvaluationDtos;
import com.tenderhaat.pattern.ScoringAlgorithm;
import com.tenderhaat.service.EvaluationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/evaluations")
public class EvaluationController {

    private final EvaluationService evaluationService;

    public EvaluationController(EvaluationService evaluationService) {
        this.evaluationService = evaluationService;
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public EvaluationDtos.EvaluationResponse createEvaluation(
        @Valid @RequestBody EvaluationDtos.CreateEvaluationRequest request
    ) {
        return evaluationService.createEvaluation(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public EvaluationDtos.EvaluationResponse updateEvaluation(
        @PathVariable Long id,
        @Valid @RequestBody EvaluationDtos.UpdateEvaluationRequest request
    ) {
        return evaluationService.updateEvaluation(id, request);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteEvaluation(@PathVariable Long id) {
        evaluationService.deleteEvaluation(id);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'BUYER')")
    public EvaluationDtos.EvaluationResponse getEvaluation(@PathVariable Long id) {
        return evaluationService.getEvaluation(id);
    }

    @GetMapping("/tender/{tenderId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'BUYER')")
    public List<EvaluationDtos.EvaluationResponse> listForTender(@PathVariable Long tenderId) {
        return evaluationService.listEvaluationsForTender(tenderId);
    }

    @GetMapping("/tender/{tenderId}/ranking")
    @PreAuthorize("hasAnyRole('ADMIN', 'BUYER')")
    public EvaluationDtos.TenderRankingResponse rankTenderBids(
        @PathVariable Long tenderId,
        @RequestParam(required = false) ScoringAlgorithm algorithm,
        @RequestParam(required = false) BigDecimal technicalWeight,
        @RequestParam(required = false) BigDecimal financialWeight,
        @RequestParam(required = false) BigDecimal minimumTechnicalScore
    ) {
        return evaluationService.rankTenderBids(
            tenderId,
            algorithm,
            technicalWeight,
            financialWeight,
            minimumTechnicalScore
        );
    }
}
