package com.geointelli.ai.notification.service.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import com.geointelli.ai.notification.service.EventTestFixtures;
import com.geointelli.ai.notification.service.config.NotificationJsonConfig;
import com.geointelli.ai.notification.service.dto.ContactRequestPayloadDTO;
import com.geointelli.ai.notification.service.entity.Notification;
import com.geointelli.ai.notification.service.entity.NotificationPreference;
import com.geointelli.ai.notification.service.repository.ConsumedAlertEventRepository;
import com.geointelli.ai.notification.service.repository.EmailQueueRepository;
import com.geointelli.ai.notification.service.repository.NotificationRepository;
import com.geointelli.ai.notification.service.service.AccountNoticeEmailService;
import com.geointelli.ai.notification.service.service.NotificationPreferenceService;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Contact notifications name the buyer and the street address; events without an address read exactly as before. */
class ContactRequestNotificationTextTest {
    static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    static final String OPEN = " Open GeoZentra to view the request and contact details.";
    static final String WITHOUT_ADDRESS = "A user requested contact about property 100." + OPEN;
    final JsonMapper json = new NotificationJsonConfig().notificationEventMapper();
    final AlertEventDecoderServiceImpl decoder = EventTestFixtures.decoder(FACTORY);
    final ConsumedAlertEventRepository receipts = mock(ConsumedAlertEventRepository.class);
    final NotificationRepository notifications = mock(NotificationRepository.class);
    final NotificationPreferenceService preferences = mock(NotificationPreferenceService.class);
    final EmailQueueRepository emailQueue = mock(EmailQueueRepository.class);
    final AccountNoticeEmailService accountNotices = mock(AccountNoticeEmailService.class);
    final AlertEventConsumptionServiceImpl consumption = new AlertEventConsumptionServiceImpl(receipts, notifications,
            Clock.fixed(Instant.parse("2020-01-01T00:00:01Z"), ZoneOffset.UTC), preferences, emailQueue,
            accountNotices);

    /** The payload contract before the address fields, as a notification-service not yet upgraded reads it. */
    record PreviousContactPayload(Long contactRequestId, Long leadId, Long propertyId, String contactName,
            String contactEmail, String contactPhone, String message) {}

    @AfterAll static void close() { FACTORY.close(); }

    @BeforeEach void recipientWithDefaultPreferences() {
        when(receipts.claim(anyString(), anyString(), anyString(), any())).thenReturn(1);
        when(preferences.lockForRecipient("professional")).thenReturn(new NotificationPreference());
        when(notifications.saveAndFlush(any(Notification.class))).thenAnswer(call -> call.getArgument(0));
    }

    private static String fixture(String name) throws IOException {
        try (var stream = ContactRequestNotificationTextTest.class.getResourceAsStream(name)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private Notification consume(String body) {
        assertTrue(consumption.consume(decoder.decode(body.getBytes(StandardCharsets.UTF_8))));
        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).saveAndFlush(saved.capture());
        return saved.getValue();
    }

    private static ContactRequestPayloadDTO payload(String name, String address, String city) {
        return new ContactRequestPayloadDTO(1L, 2L, 100L, name, "jane@example.com", null, null, address, city);
    }

    @Test void eventWithoutAddressKeepsTheCurrentText() throws Exception {
        Notification notification = consume(fixture("/contact-request-v1.json"));
        assertEquals("New property contact request", notification.getTitle());
        assertEquals("A user requested contact about property 100. Open GeoZentra to view the request and contact "
                + "details.", notification.getMessage());
    }

    @Test void eventWithAddressNamesTheBuyerAndTheAddress() throws Exception {
        Notification notification = consume(fixture("/contact-request-address-v1.json"));
        assertEquals("New property contact request", notification.getTitle());
        assertEquals("Jane Doe asked about 13111 SW 82nd St, Miami. Open GeoZentra to view the request and contact "
                + "details.", notification.getMessage());
        JsonNode stored = json.readTree(notification.getPayload());
        assertEquals("13111 SW 82nd St", stored.get("propertyAddress").asString());
        assertEquals("Miami", stored.get("propertyCity").asString());
    }

    @Test void withoutCityNamesTheStreetAddressOnly() {
        assertEquals("Jane Doe asked about 13111 SW 82nd St." + OPEN,
                ContactRequestNotificationText.message(100L, payload("Jane Doe", "13111 SW 82nd St", null)));
        assertEquals("Jane Doe asked about 13111 SW 82nd St." + OPEN,
                ContactRequestNotificationText.message(100L, payload("Jane Doe", "13111 SW 82nd St", " ")));
    }

    @ParameterizedTest @NullSource @ValueSource(strings = {"", "   "})
    void withoutNameTheBuyerIsAUser(String name) {
        assertEquals("A user asked about 13111 SW 82nd St, Miami." + OPEN,
                ContactRequestNotificationText.message(100L, payload(name, "13111 SW 82nd St", "Miami")));
    }

    @ParameterizedTest @NullSource @ValueSource(strings = {"", "  \n "})
    void withoutStreetAddressTheCurrentTextIsKept(String address) {
        assertEquals(WITHOUT_ADDRESS,
                ContactRequestNotificationText.message(100L, payload("Jane Doe", address, "Miami")));
    }

    @Test void valuesAreShownOnOneLine() {
        assertEquals("Jane Doe asked about 13111 SW 82nd St, Miami." + OPEN, ContactRequestNotificationText
                .message(100L, payload(" Jane\nDoe ", "13111  SW 82nd St\r\n", "\tMiami ")));
    }

    @Test void addressEndingWithAPeriodGetsNoSecondOne() {
        assertEquals("Jane Doe asked about 400 Ocean Dr." + OPEN,
                ContactRequestNotificationText.message(100L, payload("Jane Doe", "400 Ocean Dr.", null)));
    }

    @Test void overlongValuesAreNotNamedAndDoNotRejectTheEvent() throws Exception {
        String longText = "x".repeat(256);
        assertEquals("Jane Doe asked about 13111 SW 82nd St." + OPEN,
                ContactRequestNotificationText.message(100L, payload("Jane Doe", "13111 SW 82nd St", longText)));
        Notification notification = consume(fixture("/contact-request-address-v1.json")
                .replace("13111 SW 82nd St", longText));
        assertEquals(WITHOUT_ADDRESS, notification.getMessage());
    }

    @Test void oldPayloadWithoutAddressFieldsRoundTrips() throws Exception {
        JsonNode old = json.readTree(fixture("/contact-request-v1.json")).get("payload");
        assertFalse(old.has("propertyAddress"));
        assertFalse(old.has("propertyCity"));
        ContactRequestPayloadDTO read = json.treeToValue(old, ContactRequestPayloadDTO.class);
        assertEquals(new ContactRequestPayloadDTO(1L, 2L, 100L, "Person", "person@example.com", null,
                "Arrange a viewing", null, null), read);
        assertEquals(read, json.readValue(json.writeValueAsString(read), ContactRequestPayloadDTO.class));
        var decoded = decoder.decode(fixture("/contact-request-v1.json").getBytes(StandardCharsets.UTF_8));
        assertEquals(read, decoded.contactPayload());
    }

    @Test void previousContractReadsANewPayload() throws Exception {
        JsonNode added = json.readTree(fixture("/contact-request-address-v1.json")).get("payload");
        PreviousContactPayload previous = json.treeToValue(added, PreviousContactPayload.class);
        assertEquals(new PreviousContactPayload(1L, 2L, 100L, "Jane Doe", "jane@example.com", null,
                "Arrange a viewing"), previous);
    }
}
