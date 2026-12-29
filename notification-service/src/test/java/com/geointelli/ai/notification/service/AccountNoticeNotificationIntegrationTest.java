package com.geointelli.ai.notification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import com.geointelli.ai.notification.service.exception.InvalidAlertEventException;
import com.geointelli.ai.notification.service.repository.NotificationRepository;
import com.geointelli.ai.notification.service.service.AlertEventConsumptionService;
import com.geointelli.ai.notification.service.service.AlertEventDecoderService;
import com.geointelli.ai.notification.service.service.impl.AccountNoticeDecoderTest;

/**
 * Opt-in real database delivery of the account notices (Flyway runs V1 to V6); no Rabbit listener or external email
 * sending is enabled.
 */
@EnabledIfSystemProperty(named = "account.notice.test.url",
        matches = "jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/[a-z0-9_]+_test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.rabbitmq.listener.simple.auto-startup=false", "management.health.rabbit.enabled=false",
        "notifications.email.enabled=false", "spring.datasource.hikari.data-source-properties.sslmode=disable" })
class AccountNoticeNotificationIntegrationTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty("account.notice.test.url"));
        registry.add("spring.datasource.username",
                () -> System.getProperty("account.notice.test.user", "notification_test"));
        registry.add("spring.datasource.password",
                () -> System.getenv().getOrDefault("ACCOUNT_NOTICE_TEST_DB_PASSWORD", ""));
    }

    @Autowired
    AlertEventDecoderService decoder;
    @Autowired
    AlertEventConsumptionService consumption;
    @Autowired
    NotificationRepository notifications;
    @Autowired
    JdbcTemplate jdbc;

    @BeforeEach
    void clear() {
        jdbc.execute("TRUNCATE notification_email_queue,notification_email_deliveries,notifications,"
                + "consumed_alert_events,notification_preferences RESTART IDENTITY");
    }

    private boolean consume(String fixture) throws Exception {
        return consumption.consume(decoder.decode(AccountNoticeDecoderTest.fixture(fixture)
                .getBytes(StandardCharsets.UTF_8)));
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    @Test
    void rejectedLicenseIsShownAndEmailedOnceEvenWithEmailsTurnedOff() throws Exception {
        jdbc.update("INSERT INTO notification_preferences"
                + "(recipient_keycloak_id,updated_at,in_app_enabled,email_enabled)"
                + " VALUES('kc-applicant',now(),false,false)");

        assertTrue(consume("realtor-license-rejected"));
        assertFalse(consume("realtor-license-rejected"));

        var notification = notifications.findByEventId("realtor-license-rejected:40").orElseThrow();
        assertEquals("REALTOR_LICENSE_REJECTED", notification.getEventType());
        assertEquals("kc-applicant", notification.getRecipientKeycloakId());
        assertTrue(notification.isInAppVisible());
        assertTrue(notification.getMessage().contains("Reason: The number does not match the name on the license."));
        assertTrue(notification.getPayload().contains("\"link\""));
        assertEquals(1, notifications.count());
        assertEquals(1, count("SELECT count(*) FROM notification_email_deliveries WHERE cadence='ACCOUNT' "
                + "AND recipient_email='applicant@example.com' AND status='QUEUED' "
                + "AND subject='Your GeoZentra realtor license was not verified'"));
        assertEquals(1, count("SELECT count(*) FROM notification_email_queue"));
    }

    @Test
    void revokedRoleIsShownAndEmailedWithoutAPreferenceRow() throws Exception {
        assertTrue(consume("role-revoked"));

        var notification = notifications.findByEventId("role-revoked:90").orElseThrow();
        assertEquals("Your lender access was removed", notification.getTitle());
        assertEquals(1, count("SELECT count(*) FROM notification_preferences WHERE recipient_keycloak_id='kc-user'"));
        assertEquals(1, count("SELECT count(*) FROM notification_email_deliveries"
                + " WHERE recipient_email='user@example.com'"));
    }

    @Test
    void adminNoticesAreInAppOnlyAndEachAdminGetsTheirOwn() throws Exception {
        String other = AccountNoticeDecoderTest.fixture("realtor-license-submitted")
                .replace("kc-admin-1", "kc-admin-2");

        assertTrue(consume("realtor-license-submitted"));
        assertTrue(consumption.consume(decoder.decode(other.getBytes(StandardCharsets.UTF_8))));
        assertTrue(consume("role-request-pending"));

        assertEquals(3, notifications.count());
        assertEquals(2, count("SELECT count(*) FROM notifications WHERE event_type='REALTOR_LICENSE_SUBMITTED'"));
        assertEquals(1, count("SELECT count(*) FROM notifications WHERE recipient_keycloak_id='kc-admin-2'"));
        assertEquals(0, count("SELECT count(*) FROM notification_email_deliveries"));
        assertEquals(0, count("SELECT count(*) FROM notification_email_queue"));
        assertEquals(0, count("SELECT count(*) FROM notification_preferences"));
    }

    @Test
    void sameEventIdWithDifferentContentIsRejected() throws Exception {
        consume("role-revoked");
        String changed = AccountNoticeDecoderTest.fixture("role-revoked").replace("Organization closed", "Other");

        assertThrows(InvalidAlertEventException.class,
                () -> consumption.consume(decoder.decode(changed.getBytes(StandardCharsets.UTF_8))));
        assertEquals(1, notifications.count());
    }

    @Test
    void anAccountNoticeCannotBeStoredAgainstAProperty() {
        jdbc.update("INSERT INTO consumed_alert_events(event_id,source,fingerprint,received_at) "
                + "VALUES('x',  'property-service', 'f', now())");
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update("INSERT INTO notifications(event_id,"
                + "recipient_keycloak_id,event_type,property_id,source_change_id,title,message,payload,occurred_at,"
                + "created_at) VALUES('x','kc','ROLE_REVOKED',1,'role-grant-event:1','t','m','{}',now(),now())"));
    }
}
