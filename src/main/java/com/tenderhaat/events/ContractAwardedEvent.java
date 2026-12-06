package com.tenderhaat.events;

import java.math.BigDecimal;
import java.time.Instant;

public record ContractAwardedEvent(
    Long awardId,
    Long tenderId,
    String tenderCode,
    Long winningBidId,
    Long buyerOrgId,
    Long winningSupplierOrgId,
    String winningSupplierName,
    BigDecimal awardAmount,
    Instant occurredAt
) {}
