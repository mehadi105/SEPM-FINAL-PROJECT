package com.tenderhaat.controller;

import com.tenderhaat.dto.ApprovalDtos;
import com.tenderhaat.service.ApprovalService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/approvals")
public class ApprovalController {

    private final ApprovalService approvalService;

    public ApprovalController(ApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    public ApprovalDtos.RecommendationView recommendWinner(@Valid @RequestBody ApprovalDtos.RecommendRequest request) {
        return approvalService.recommendWinner(request);
    }

    @GetMapping("/pending")
    @PreAuthorize("hasRole('BUYER')")
    public List<ApprovalDtos.PendingApprovalSummary> listPendingForBuyer() {
        return approvalService.listPendingApprovalsForBuyer();
    }

    @GetMapping("/tender/{tenderId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'BUYER')")
    public ApprovalDtos.ApprovalStatusResponse getApprovalStatus(@PathVariable Long tenderId) {
        return approvalService.getApprovalStatus(tenderId);
    }

    @PostMapping("/{tenderId}/approve")
    @PreAuthorize("hasRole('BUYER')")
    public ApprovalDtos.ApprovalOutcomeResponse approve(
        @PathVariable Long tenderId,
        @Valid @RequestBody(required = false) ApprovalDtos.ApproveRequest request
    ) {
        return approvalService.approveRecommendation(tenderId, request);
    }

    @PostMapping("/{tenderId}/reject")
    @PreAuthorize("hasRole('BUYER')")
    public ApprovalDtos.ApprovalOutcomeResponse reject(
        @PathVariable Long tenderId,
        @Valid @RequestBody ApprovalDtos.RejectRequest request
    ) {
        return approvalService.rejectRecommendation(tenderId, request);
    }
}
