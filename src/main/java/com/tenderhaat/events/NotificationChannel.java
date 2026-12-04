package com.tenderhaat.events;

/**
 * Outbound notification channel abstraction decoupled from transactional procurement services.
 */
public interface NotificationChannel {
    void send(NotificationMessage message);
}
