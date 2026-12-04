package com.tenderhaat.controller;

import com.tenderhaat.dto.BidDtos;
import com.tenderhaat.service.BidService;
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
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/bids")
public class BidController {

    private final BidService bidService;

    public BidController(BidService bidService) {
        this.bidService = bidService;
    }

    @PostMapping
    @PreAuthorize("hasRole('SELLER')")
    @ResponseStatus(HttpStatus.CREATED)
    public BidDtos.BidResponse submitBid(@Valid @RequestBody BidDtos.SubmitBidRequest request) {
        return bidService.submitBid(request);
    }

    @GetMapping("/mine")
    @PreAuthorize("hasRole('SELLER')")
    public List<BidDtos.BidResponse> listOwnBids() {
        return bidService.listOwnBids();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SELLER', 'BUYER', 'ADMIN')")
    public BidDtos.BidResponse getBidDetail(@PathVariable Long id) {
        return bidService.getBidDetail(id);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('SELLER')")
    public BidDtos.BidResponse updateBid(
        @PathVariable Long id,
        @Valid @RequestBody BidDtos.UpdateBidRequest request
    ) {
        return bidService.updateBid(id, request);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('SELLER')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdrawBid(@PathVariable Long id) {
        bidService.withdrawBid(id);
    }

    @GetMapping("/tender/{tenderId}")
    @PreAuthorize("hasAnyRole('BUYER', 'ADMIN')")
    public List<BidDtos.BidResponse> getOpenedBidsForTender(@PathVariable Long tenderId) {
        return bidService.getOpenedBidsForTender(tenderId);
    }
}
