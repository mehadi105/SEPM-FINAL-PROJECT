package com.tenderhaat.events;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class LoggingNotificationChannel implements NotificationChannel {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotificationChannel.class);

    @Override
    public void send(NotificationMessage message) {
        log.info(
            "Procurement notification [type={}, orgId={}, tenderId={}]: {}",
            message.eventType(),
            message.targetOrgId(),
            message.tenderId(),
            message.subject()
        );
    }
}
