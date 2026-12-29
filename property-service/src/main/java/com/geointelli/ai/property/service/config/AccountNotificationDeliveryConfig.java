package com.geointelli.ai.property.service.config;

import com.geointelli.ai.property.service.service.AccountNotificationOutboxService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Sends the account notices of the outbox (V78) to RabbitMQ. It is switched on with, and uses the settings of, the
 * license-verified events ({@code realtor-license-notifications.*}), whose configuration also declares the exchange,
 * the queue and the binding. With publishing off, the notices wait in the outbox.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "realtor-license-notifications", name = "publisher-enabled", havingValue = "true")
@RequiredArgsConstructor
public class AccountNotificationDeliveryConfig {
    private static final Logger log = LoggerFactory.getLogger(AccountNotificationDeliveryConfig.class);
    private final AccountNotificationOutboxService publishing;
    private final RealtorLicenseNotificationProperties settings;

    /** Publishes up to batchSize due notices per poll; a failure is logged and retried at the next poll. */
    @Scheduled(fixedDelayString = "${realtor-license-notifications.poll-delay-millis:5000}")
    public void publish() {
        try {
            for (int index = 0; index < settings.getBatchSize(); index++) {
                if (Thread.currentThread().isInterrupted() || !publishing.processNext()) break;
            }
        } catch (RuntimeException error) {
            log.warn("Account notice publishing failed: {}", error.getClass().getSimpleName());
        }
    }
}
