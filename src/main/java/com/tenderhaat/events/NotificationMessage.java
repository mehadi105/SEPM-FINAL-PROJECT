package com.tenderhaat.events;

import java.time.Instant;

public record NotificationMessage(
    String eventType,
    Long targetOrgId,
    Long tenderId,
    String subject,
    String summary,
    Instant occurredAt
) {}
