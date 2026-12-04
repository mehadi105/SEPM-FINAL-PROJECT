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
@RequestMapping("/api/audit")
public class AuditController {

    private final ApprovalService approvalService;

    public AuditController(ApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    @GetMapping("/tender/{tenderId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'BUYER')")
    public List<ApprovalDtos.AuditEventView> listTenderAuditEvents(@PathVariable Long tenderId) {
        return approvalService.listAuditEventsForTender(tenderId);
    }
}
