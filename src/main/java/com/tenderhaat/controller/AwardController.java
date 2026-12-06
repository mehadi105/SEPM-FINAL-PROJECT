package com.tenderhaat.controller;

import com.tenderhaat.dto.ApprovalDtos;
import com.tenderhaat.service.ApprovalService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/awards")
public class AwardController {

    private final ApprovalService approvalService;

    public AwardController(ApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    @GetMapping("/tender/{tenderId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'BUYER', 'SELLER')")
    public ApprovalDtos.AwardResponse getAwardByTenderId(@PathVariable Long tenderId) {
        return approvalService.getAwardByTenderId(tenderId);
    }

    @GetMapping("/mine")
    @PreAuthorize("hasAnyRole('ADMIN', 'BUYER', 'SELLER')")
    public List<ApprovalDtos.AwardResponse> listMyAwards() {
        return approvalService.listAwardsForCurrentUser();
    }
}
