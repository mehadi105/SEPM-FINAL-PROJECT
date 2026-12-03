package com.tenderhaat.controller;

import com.tenderhaat.domain.model.TenderStatus;
import com.tenderhaat.dto.TenderDtos;
import com.tenderhaat.service.TenderService;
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
@RequestMapping("/api/tenders")
public class TenderController {

    private final TenderService tenderService;

    public TenderController(TenderService tenderService) {
        this.tenderService = tenderService;
    }

    @PostMapping
    @PreAuthorize("hasRole('BUYER')")
    @ResponseStatus(HttpStatus.CREATED)
    public TenderDtos.TenderDetailResponse createDraft(@Valid @RequestBody TenderDtos.CreateTenderRequest request) {
        return tenderService.createDraft(request);
    }

    @GetMapping
    public List<TenderDtos.TenderSummaryResponse> browsePublicTenders(
        @RequestParam(required = false) TenderStatus status,
        @RequestParam(required = false) String keyword,
        @RequestParam(required = false) BigDecimal minBudget,
        @RequestParam(required = false) BigDecimal maxBudget,
        @RequestParam(defaultValue = "false") boolean openOnly
    ) {
        return tenderService.browsePublicTenders(status, keyword, minBudget, maxBudget, openOnly);
    }

    @GetMapping("/mine")
    @PreAuthorize("hasRole('BUYER')")
    public List<TenderDtos.TenderSummaryResponse> listOwnTenders(
        @RequestParam(required = false) TenderStatus status,
        @RequestParam(required = false) String keyword
    ) {
        return tenderService.listOwnTenders(status, keyword);
    }

    @GetMapping("/{id}")
    public TenderDtos.TenderDetailResponse getTenderDetail(@PathVariable Long id) {
        return tenderService.getTenderDetail(id);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('BUYER')")
    public TenderDtos.TenderDetailResponse updateDraft(
        @PathVariable Long id,
        @Valid @RequestBody TenderDtos.UpdateTenderRequest request
    ) {
        return tenderService.updateDraft(id, request);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('BUYER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDraft(@PathVariable Long id) {
        tenderService.deleteDraft(id);
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize("hasRole('BUYER')")
    public TenderDtos.TenderDetailResponse publish(@PathVariable Long id) {
        return tenderService.publish(id);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasRole('BUYER')")
    public TenderDtos.TenderDetailResponse close(@PathVariable Long id) {
        return tenderService.close(id);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasRole('BUYER')")
    public TenderDtos.TenderDetailResponse cancel(
        @PathVariable Long id,
        @Valid @RequestBody(required = false) TenderDtos.CancelTenderRequest request
    ) {
        return tenderService.cancel(id, request);
    }
}
