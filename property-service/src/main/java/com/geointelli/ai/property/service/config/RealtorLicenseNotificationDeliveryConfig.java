package com.geointelli.ai.property.service.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import com.geointelli.ai.property.service.service.RealtorLicenseNotificationOutboxService;
import lombok.RequiredArgsConstructor;

/**
 * Sends the license-verified events of the outbox to RabbitMQ (SCRUM-222). Only when
 * {@code realtor-license-notifications.publisher-enabled} is true; otherwise this instance does not connect to RabbitMQ
 * for them and the events wait in the outbox.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "realtor-license-notifications", name = "publisher-enabled", havingValue = "true")
@RequiredArgsConstructor
public class RealtorLicenseNotificationDeliveryConfig {
    private static final Logger log = LoggerFactory.getLogger(RealtorLicenseNotificationDeliveryConfig.class);
    private final RealtorLicenseNotificationOutboxService publishing;
    private final RealtorLicenseNotificationProperties settings;

    /**
     * The exchange, the notification queue and the binding of the account-notice routing key, so a publication is
     * routed even before the notification service has declared them.
     *
     * @return the declarations RabbitAdmin applies on connection
     */
    @Bean
    public Declarables realtorLicenseNotificationDestination() {
        TopicExchange exchange = new TopicExchange(settings.getExchange(), true, false);
        Queue queue = new Queue(settings.getQueue(), true);
        return new Declarables(exchange, queue, BindingBuilder.bind(queue).to(exchange).with(settings.getRoutingKey()));
    }

    /** Publishes up to batchSize due events per poll; a failure is logged and retried at the next poll. */
    @Scheduled(fixedDelayString = "${realtor-license-notifications.poll-delay-millis:5000}")
    public void publish() {
        try {
            for (int index = 0; index < settings.getBatchSize(); index++) {
                if (Thread.currentThread().isInterrupted() || !publishing.processNext()) break;
            }
        } catch (RuntimeException error) {
            log.warn("Realtor license notification publishing failed: {}", error.getClass().getSimpleName());
        }
    }
}
