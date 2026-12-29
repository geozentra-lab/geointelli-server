package com.geointelli.ai.property.service.service.impl;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import com.geointelli.ai.property.service.config.RealtorLicenseNotificationProperties;
import com.geointelli.ai.property.service.service.RealtorLicenseEventPublisher;
import lombok.RequiredArgsConstructor;

/**
 * Persistent, mandatory publication with publisher confirms, on the existing RabbitTemplate and connection settings
 * (the same as the contact-request publisher).
 */
@Service
@RequiredArgsConstructor
public class RabbitRealtorLicenseEventPublisherImpl implements RealtorLicenseEventPublisher {
    private final RabbitTemplate rabbit;
    private final RealtorLicenseNotificationProperties settings;

    /** {@inheritDoc} */
    @Override
    public void publish(String eventId, String eventJson) throws Exception {
        publish(eventId, RealtorLicenseNotificationServiceImpl.EVENT_TYPE, eventJson);
    }

    /** {@inheritDoc} */
    @Override
    public void publish(String eventId, String eventType, String eventJson) throws Exception {
        MessageProperties properties = new MessageProperties();
        properties.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        properties.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        properties.setMessageId(eventId);
        properties.setType(eventType);
        properties.setAppId("property-service");
        CorrelationData correlation = new CorrelationData(eventId);
        rabbit.send(settings.getExchange(), settings.getRoutingKey(),
            new Message(eventJson.getBytes(StandardCharsets.UTF_8), properties), correlation);
        var confirm = correlation.getFuture().get(settings.getConfirmTimeoutSeconds(), TimeUnit.SECONDS);
        if (!confirm.isAck() || correlation.getReturned() != null)
            throw new IllegalStateException("BROKER_DELIVERY_FAILED");
    }
}
