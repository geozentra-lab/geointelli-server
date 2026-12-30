package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.sql.Connection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.geointelli.ai.property.service.config.ContactRequestProperties;
import com.geointelli.ai.property.service.dto.ProfessionalMatch;
import com.geointelli.ai.property.service.dto.PropertyContactRequest;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.ContactRequestOutboxRepository;
import com.geointelli.ai.property.service.repository.JdbcProfessionalRankingRepository;
import com.geointelli.ai.property.service.service.ContactRequestEventPublisher;
import com.geointelli.ai.property.service.service.ContactRequestOutboxService;
import com.geointelli.ai.property.service.service.ContactRequestService;
import com.geointelli.ai.property.service.service.CrmLeadService;
import com.geointelli.ai.property.service.service.CurrentUserService;

/** Real PostgreSQL transactions verify requester/recipient ownership, CRM atomicity, locks and outbox recovery. */
@DataJpaTest(showSql=false, properties={
    "spring.datasource.url=${contact.test.url:jdbc:postgresql://127.0.0.1:55448/contacts_test}",
    "spring.datasource.username=notification_test", "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.postgresql.Driver",
    "spring.jpa.hibernate.ddl-auto=none", "spring.flyway.enabled=false",
    "contact-requests.publisher-enabled=false", "logging.level.org.hibernate.SQL=OFF"
})
@AutoConfigureTestDatabase(replace=AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@EnabledIfSystemProperty(named="contact.test.url", matches="jdbc:postgresql://127\\.0\\.0\\.1:.*?/contacts_test")
@Import({ContactRequestServiceImpl.class, JdbcProfessionalRankingRepository.class, CrmInboundContactServiceImpl.class,
    CrmActivityServiceImpl.class,
    CrmValidationServiceImpl.class, CrmLeadServiceImpl.class, ContactRequestOutboxServiceImpl.class,
    ContactRequestProperties.class, CrmIntegrationTest.Beans.class})
@Transactional(propagation=Propagation.NOT_SUPPORTED)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContactRequestServiceImplTest {
    @Autowired ContactRequestService contacts;
    @Autowired ContactRequestOutboxService publishing;
    @Autowired ContactRequestOutboxRepository outbox;
    @Autowired ContactRequestProperties settings;
    @Autowired CrmLeadService leads;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @MockBean CurrentUserService currentUser;
    @MockBean ContactRequestEventPublisher broker;

    @BeforeAll void schema() throws Exception {
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            String url = connection.getMetaData().getURL();
            assertTrue(url.startsWith("jdbc:postgresql://127.0.0.1:") && url.endsWith("/contacts_test"));
            for (String table : List.of("realtor_service_zips","zcta_boundaries","contact_request_outbox",
                    "property_contact_requests","crm_activities",
                    "crm_tasks","crm_transactions","crm_leads","crm_clients","properties","counties","states","realtor_license_verifications",
                    "role_grant_events","users","addresses"))
                jdbc.execute("DROP TABLE IF EXISTS " + table);
            jdbc.execute("""
                CREATE TABLE users(id BIGINT PRIMARY KEY, keycloak_user_id VARCHAR(255) UNIQUE NOT NULL,
                    username VARCHAR(255), email VARCHAR(255), first_name VARCHAR(255), last_name VARCHAR(255),
                    persona VARCHAR(40), onboarding_completed_at TIMESTAMPTZ,
                    created_at TIMESTAMP NOT NULL DEFAULT NOW(), updated_at TIMESTAMP NOT NULL DEFAULT NOW())
                """);
            // SCRUM-204: a contactable realtor is an active realtor (verified license valid today, role not revoked)
            jdbc.execute("""
                CREATE TABLE realtor_license_verifications(id BIGSERIAL PRIMARY KEY, user_id BIGINT NOT NULL,
                    status VARCHAR(20) NOT NULL, license_expiration_date DATE,
                    licensing_state CHAR(2) NOT NULL DEFAULT 'FL', brokerage_name VARCHAR(160))
                """);
            jdbc.execute("""
                CREATE TABLE role_grant_events(id BIGSERIAL PRIMARY KEY, user_id BIGINT NOT NULL,
                    role VARCHAR(20) NOT NULL, action VARCHAR(10) NOT NULL)
                """);
            // SCRUM-250: a property's state comes from its county
            jdbc.execute("CREATE TABLE states(id BIGINT PRIMARY KEY, code VARCHAR(2) NOT NULL)");
            jdbc.execute("CREATE TABLE counties(id BIGINT PRIMARY KEY, state_id BIGINT NOT NULL, fips_code CHAR(5))");
            jdbc.execute("CREATE TABLE properties(id BIGINT PRIMARY KEY, county_id BIGINT)");
            jdbc.execute("CREATE TABLE addresses(id BIGINT PRIMARY KEY, property_id BIGINT, address VARCHAR(255), "
                + "city VARCHAR(255), zip VARCHAR(255))");
            // ZIP areas (no geometry needed) and the realtors' service ZIPs (V74)
            jdbc.execute("CREATE TABLE zcta_boundaries(id BIGSERIAL PRIMARY KEY, zcta CHAR(5) NOT NULL UNIQUE, "
                + "state_code CHAR(2) NOT NULL, county_fips5s VARCHAR(5)[] NOT NULL)");
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V21__add_clients_leads_and_activity.sql"));
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V23__add_crm_tasks_and_transactions.sql"));
            ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/migration/V25__add_property_contact_requests.sql"));
            ScriptUtils.executeSqlScript(connection,
                new ClassPathResource("db/migration/V74__add_realtor_service_zips.sql"));
            // the index the ranking reads a realtor's requests through, applied twice: it must be safe to run again
            for (int run = 0; run < 2; run++)
                ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V79__add_contact_request_professional_submitted_index.sql"));
        }
        json.registerModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    @BeforeEach void setup() {
        for (String table : List.of("realtor_service_zips","zcta_boundaries","contact_request_outbox",
                    "property_contact_requests","crm_activities",
                "crm_tasks","crm_transactions","crm_leads","crm_clients","properties","counties","states","realtor_license_verifications",
                    "role_grant_events","users","addresses"))
            jdbc.update("DELETE FROM " + table);
        // A listed or contactable realtor needs a first and a last name
        jdbc.update("INSERT INTO users(id,keycloak_user_id,persona,first_name,last_name) VALUES "
            + "(7,'requester','USER','User','Buyer'),(8,'professional','REALTOR','Realtor','Eight'),"
            + "(9,'outsider','REALTOR','Other','Nine')");
        // only 8 is an active realtor; 9 keeps the legacy REALTOR persona without a license, which no longer counts
        jdbc.update("INSERT INTO realtor_license_verifications(user_id,status,license_expiration_date) VALUES "
            + "(8,'VERIFIED',?),(9,'PENDING_REVIEW',NULL)", today().plusDays(30));
        jdbc.update("INSERT INTO states VALUES(1,'FL'),(2,'AZ')");
        jdbc.update("INSERT INTO counties VALUES(10,1),(20,2)");
        jdbc.update("INSERT INTO properties VALUES(100,10)");
        jdbc.update("INSERT INTO addresses(id,property_id,address,city) VALUES(1,100,' 13111 SW 82nd St ','Miami')");
        User professional = new User(); professional.setId(8L);
        when(currentUser.getCurrentUserEntity()).thenReturn(professional);
        reset(broker);
        settings.setPublisherEnabled(false);
        settings.setMaxAttempts(10);
    }

    private PropertyContactRequest request() {
        return new PropertyContactRequest(100L,8L," Person "," PERSON@example.com ",null,
            " Arrange a viewing ",true,"property-contact-v1");
    }
    private PropertyContactRequest message(String message) {
        var r=request();
        return new PropertyContactRequest(r.propertyId(),r.professionalUserId(),r.contactName(),r.contactEmail(),null,message,true,r.consentVersion());
    }
    private long count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Long.class); }
    /** The UTC day the service checks licenses on; CURRENT_DATE would follow the session's time zone. */
    private static LocalDate today() { return LocalDate.now(ZoneOffset.UTC); }
    private void status(HttpStatus expected,Runnable action) {
        assertEquals(expected,assertThrows(ResponseStatusException.class,action::run).getStatusCode());
    }

    @Test void createsRecipientOwnedLeadConsentAndEventAtomically() throws Exception {
        var result=contacts.submit(7L,request(),"one");
        assertTrue(result.created());
        assertEquals("SUBMITTED",result.request().status());
        assertEquals("PENDING",result.request().deliveryStatus());
        assertEquals(8L,jdbc.queryForObject("SELECT user_id FROM crm_leads",Long.class));
        assertEquals(8L,jdbc.queryForObject("SELECT user_id FROM crm_clients",Long.class));
        assertEquals("person@example.com",jdbc.queryForObject("SELECT email FROM crm_clients",String.class));
        assertTrue(jdbc.queryForObject("SELECT consent FROM property_contact_requests",Boolean.class));
        assertEquals("SUBMITTED",jdbc.queryForObject("SELECT status FROM property_contact_requests",String.class));
        assertEquals(2,count("crm_activities"));
        var event=json.readTree(outbox.findByRequestId(result.request().id()).orElseThrow().getEventJson());
        assertEquals("professional",event.get("userId").asText());
        assertTrue(event.get("alertRuleId").isNull());
        assertEquals(100,event.get("payload").get("propertyId").asLong());
        assertEquals("person@example.com",event.get("payload").get("contactEmail").asText());
        assertEquals("13111 SW 82nd St",event.get("payload").get("propertyAddress").asText());
        assertEquals("Miami",event.get("payload").get("propertyCity").asText());
        verifyNoInteractions(broker);
    }

    @Test void propertyWithoutAddressSendsNullAddressFields() throws Exception {
        jdbc.update("DELETE FROM addresses");
        var result=contacts.submit(7L,request(),"no-address");
        var payload=json.readTree(outbox.findByRequestId(result.request().id()).orElseThrow().getEventJson())
            .get("payload");
        assertTrue(payload.get("propertyAddress").isNull());
        assertTrue(payload.get("propertyCity").isNull());
    }

    @Test void sameKeyReplaysAndDifferentInputConflicts() {
        var first=contacts.submit(7L,request(),"same");
        var replay=contacts.submit(7L,request(),"same");
        assertFalse(replay.created());
        assertEquals(first.request(),replay.request());
        status(HttpStatus.CONFLICT,()->contacts.submit(7L,message("Different"),"same"));
        assertEquals(1,count("crm_leads")); assertEquals(1,count("contact_request_outbox"));
    }

    @Test void phoneOnlySubmissionsAreValidWithoutInferringClientIdentity() {
        var phone = new PropertyContactRequest(100L,8L,"Person",null,"+1 305 555 1111",null,true,"property-contact-v1");
        contacts.submit(7L,phone,"phone-one");
        contacts.submit(7L,phone,"phone-one");
        assertEquals(1,count("crm_clients"));
        contacts.submit(7L,phone,"phone-two");
        assertEquals(2,count("crm_clients"));
        assertEquals(2,count("crm_leads"));
    }

    @Test void duplicateKeysAreScopedToRequesterAndClientIsReusedWithoutOverwrite() {
        var first=contacts.submit(7L,request(),"same");
        jdbc.update("UPDATE crm_clients SET name='Existing contact',phone='1234567'");
        var second=contacts.submit(9L,request(),"same");
        assertNotEquals(first.request().id(),second.request().id());
        assertEquals(2,count("crm_leads")); assertEquals(1,count("crm_clients"));
        assertEquals("Existing contact",jdbc.queryForObject("SELECT name FROM crm_clients",String.class));
        assertEquals("1234567",jdbc.queryForObject("SELECT phone FROM crm_clients",String.class));
    }

    @Test void onlyParticipantsCanReadStatusAndOnlyProfessionalCanReadCrmLead() {
        var result=contacts.submit(7L,request(),"one").request();
        assertEquals(result,contacts.get(7L,result.id()));
        assertEquals(result,contacts.get(8L,result.id()));
        status(HttpStatus.NOT_FOUND,()->contacts.get(9L,result.id()));
        User requester=new User();requester.setId(7L);
        when(currentUser.getCurrentUserEntity()).thenReturn(requester);
        status(HttpStatus.NOT_FOUND,()->leads.get(result.leadId()));
    }

    @Test void missingPropertyAndNonProfessionalDoNotCreateAnything() {
        jdbc.update("DELETE FROM properties");
        status(HttpStatus.NOT_FOUND,()->contacts.submit(7L,request(),"one"));
        jdbc.update("INSERT INTO properties VALUES(100,10)");
        jdbc.update("INSERT INTO role_grant_events(user_id,role,action) VALUES (8,'realtor','GRANT'),(8,'realtor','REVOKE')");
        status(HttpStatus.NOT_FOUND,()->contacts.submit(7L,request(),"one"));
        jdbc.update("DELETE FROM role_grant_events");
        jdbc.update("UPDATE realtor_license_verifications SET license_expiration_date=? WHERE user_id=8",
            today().minusDays(1));
        status(HttpStatus.NOT_FOUND,()->contacts.submit(7L,request(),"one"));
        jdbc.update("UPDATE realtor_license_verifications SET license_expiration_date=NULL WHERE user_id=8");
        jdbc.update("INSERT INTO role_grant_events(user_id,role,action) VALUES (8,'realtor','REVOKE'),(8,'realtor','GRANT')");
        // 9 has the legacy REALTOR persona and a pending license only: not contactable
        var toNine = new PropertyContactRequest(100L,9L,"Person","person@example.com",null,null,true,request().consentVersion());
        status(HttpStatus.NOT_FOUND,()->contacts.submit(7L,toNine,"to-nine"));
        assertTrue(contacts.submit(7L,request(),"granted-again").created());
        jdbc.update("DELETE FROM contact_request_outbox"); jdbc.update("DELETE FROM property_contact_requests");
        jdbc.update("DELETE FROM crm_activities"); jdbc.update("DELETE FROM crm_leads");
        assertEquals(0,count("property_contact_requests")); assertEquals(0,count("crm_leads"));
    }

    @Test void requiresConsentCurrentVersionContactAndValidIdempotencyKey() {
        var r=request();
        assertThrows(IllegalArgumentException.class,()->contacts.submit(7L,
            new PropertyContactRequest(100L,8L,"Person","person@example.com",null,null,false,r.consentVersion()),"one"));
        assertThrows(IllegalArgumentException.class,()->contacts.submit(7L,
            new PropertyContactRequest(100L,8L,"Person",null,null,null,true,r.consentVersion()),"one"));
        assertThrows(IllegalArgumentException.class,()->contacts.submit(7L,
            new PropertyContactRequest(100L,8L,"Person","bad email",null,null,true,r.consentVersion()),"one"));
        assertThrows(IllegalArgumentException.class,()->contacts.submit(7L,
            new PropertyContactRequest(100L,8L,"Person","person@example.com",null,null,true,"old"),"one"));
        assertThrows(IllegalArgumentException.class,()->contacts.submit(7L,r,null));
        assertEquals(0,count("property_contact_requests"));
    }

    @Test void aLeadFailureRollsBackRequestClientAndActivities() {
        jdbc.execute("ALTER TABLE crm_leads ADD CONSTRAINT test_reject_contact CHECK (source <> 'PROPERTY_CONTACT_REQUEST')");
        try {
            assertThrows(RuntimeException.class,()->contacts.submit(7L,request(),"one"));
            assertEquals(0,count("property_contact_requests")); assertEquals(0,count("crm_clients"));
            assertEquals(0,count("crm_activities")); assertEquals(0,count("contact_request_outbox"));
        } finally { jdbc.execute("ALTER TABLE crm_leads DROP CONSTRAINT test_reject_contact"); }
        assertTrue(contacts.submit(7L,request(),"one").created());
    }

    @Test void directoryReturnsOnlyProfessionalDisplayData() {
        var directory=contacts.professionals(0,20);
        assertEquals(1,directory.totalElements());
        assertEquals(8L,directory.content().get(0).id());
        assertEquals("Realtor Eight",directory.content().get(0).name());
        assertThrows(IllegalArgumentException.class,()->contacts.professionals(0,101));
        jdbc.update("UPDATE realtor_license_verifications SET status='VERIFIED',license_expiration_date=NULL WHERE user_id=9");
        var both=contacts.professionals(0,1);
        assertEquals(2,both.totalElements());
        assertEquals(9L,both.content().get(0).id());
        jdbc.update("INSERT INTO role_grant_events(user_id,role,action) VALUES (9,'realtor','REVOKE')");
        assertEquals(1,contacts.professionals(0,20).totalElements());
    }

    @Test void historicalRequestCanReplayAfterPropertyDeletionAndLeadEdits() {
        var first=contacts.submit(7L,request(),"one").request();
        jdbc.update("DELETE FROM properties");
        jdbc.update("UPDATE crm_leads SET title='Changed',stage='CONTACTED'");
        assertEquals(first,contacts.submit(7L,request(),"one").request());
        assertEquals(1,count("crm_leads"));
    }

    @Test void publisherRetriesFrozenEventAndRecordsOnlyBrokerConfirmation() throws Exception {
        var request=contacts.submit(7L,request(),"one").request();
        var row=outbox.findByRequestId(request.id()).orElseThrow();
        settings.setPublisherEnabled(true);
        doThrow(new IllegalStateException("offline")).doNothing().when(broker).publish(row.getEventId(),row.getEventJson());
        assertTrue(publishing.processNext());
        var failed=outbox.findById(row.getId()).orElseThrow();
        assertEquals("PENDING",failed.getStatus());assertEquals(1,failed.getAttempts());
        jdbc.update("UPDATE contact_request_outbox SET next_attempt_at=NOW()");
        assertTrue(publishing.processNext());
        assertEquals("SENT",contacts.get(7L,request.id()).deliveryStatus());
        assertFalse(publishing.processNext());
        verify(broker,times(2)).publish(row.getEventId(),row.getEventJson());
    }

    @Test void publisherDisabledLeavesEventPendingAndExhaustionIsVisible() throws Exception {
        var request=contacts.submit(7L,request(),"one").request();
        assertFalse(publishing.processNext()); verifyNoInteractions(broker);
        settings.setPublisherEnabled(true);settings.setMaxAttempts(1);
        doThrow(new IllegalStateException("offline")).when(broker).publish(anyString(),anyString());
        assertTrue(publishing.processNext());
        assertEquals("FAILED",contacts.get(7L,request.id()).deliveryStatus());
        assertFalse(publishing.processNext());
    }

    @Test void publishesExactPersistedBytesForIndependentConsumerContractCheck() throws Exception {
        contacts.submit(7L,request(),"contract");
        settings.setPublisherEnabled(true);
        doAnswer(call -> {
            Files.writeString(Path.of("target/contact-published-event.json"), call.getArgument(1, String.class),
                StandardCharsets.UTF_8);
            return null;
        }).when(broker).publish(anyString(),anyString());
        assertTrue(publishing.processNext());
        assertTrue(Files.size(Path.of("target/contact-published-event.json")) > 0);
    }

    private <T> List<T> together(Callable<T> a,Callable<T> b) throws Exception {
        var pool=Executors.newFixedThreadPool(2);CountDownLatch ready=new CountDownLatch(2),start=new CountDownLatch(1);
        try {
            var one=pool.submit(()->{ready.countDown();start.await();return a.call();});
            var two=pool.submit(()->{ready.countDown();start.await();return b.call();});
            assertTrue(ready.await(5,TimeUnit.SECONDS));start.countDown();
            return List.of(one.get(20,TimeUnit.SECONDS),two.get(20,TimeUnit.SECONDS));
        } finally {start.countDown();pool.shutdownNow();assertTrue(pool.awaitTermination(5,TimeUnit.SECONDS));}
    }
    @Test void concurrentSameSubmissionCreatesOneLeadAndOneEvent() throws Exception {
        var results=together(()->contacts.submit(7L,request(),"same"),()->contacts.submit(7L,request(),"same"));
        assertEquals(results.get(0).request().id(),results.get(1).request().id());
        assertNotEquals(results.get(0).created(),results.get(1).created());
        assertEquals(1,count("crm_clients"));assertEquals(1,count("crm_leads"));assertEquals(1,count("contact_request_outbox"));
    }
    @Test void concurrentPublishersClaimDifferentRows() throws Exception {
        contacts.submit(7L,request(),"one"); contacts.submit(9L,request(),"two");
        settings.setPublisherEnabled(true);
        var results=together(publishing::processNext,publishing::processNext);
        assertTrue(results.get(0));assertTrue(results.get(1));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM contact_request_outbox WHERE status='SENT'",Long.class));
        verify(broker,times(2)).publish(anyString(),anyString());
    }

    /**
     * SCRUM-250 realtors beside 8 (FL): 10 AZ only, 11 FL and AZ, 12 an expired FL license and a valid AZ one, 13 a
     * rejected FL license and a valid AZ one. Property 200 lies in Arizona, 300 has no county.
     */
    private void realtorsInSeveralStates() {
        jdbc.update("INSERT INTO users(id,keycloak_user_id,first_name,last_name) VALUES "
            + "(10,'az-only','AzOnly','Realtor'),(11,'both','Both','Realtor'),(12,'expired-fl','ExpiredFl','Realtor'),"
            + "(13,'rejected-fl','RejectedFl','Realtor')");
        jdbc.update("INSERT INTO realtor_license_verifications(user_id,status,license_expiration_date,licensing_state) VALUES "
            + "(10,'VERIFIED',NULL,'AZ'),(11,'VERIFIED',?,'FL'),(11,'VERIFIED',NULL,'AZ'),"
            + "(12,'VERIFIED',?,'FL'),(12,'VERIFIED',NULL,'AZ'),"
            + "(13,'REJECTED',NULL,'FL'),(13,'VERIFIED',NULL,'AZ')", today(), today().minusDays(1));
        jdbc.update("INSERT INTO properties VALUES(200,20),(300,NULL)");
    }
    private List<Long> ids(Long propertyId) {
        return contacts.professionals(propertyId,0,20).content().stream().map(p -> p.id()).toList();
    }
    private PropertyContactRequest about(long propertyId,long professional) {
        return new PropertyContactRequest(propertyId,professional,"Person","person@example.com",null,null,true,
            request().consentVersion());
    }

    @Test void directoryForAPropertyListsOnlyRealtorsLicensedInItsState() {
        realtorsInSeveralStates();
        // Florida: never the AZ-only realtor, nor one whose only FL license expired or was rejected
        assertEquals(List.of(11L,8L),ids(100L));
        // Arizona: every valid AZ license, whatever happened to their FL license; not the FL-only realtor
        assertEquals(List.of(13L,12L,11L,10L),ids(200L));
        // without a property, every active realtor, as before
        assertEquals(List.of(13L,12L,11L,10L,8L),ids(null));
        assertEquals(5,contacts.professionals(0,20).totalElements());
        // a property without a county has no known state: an empty page
        var none=contacts.professionals(300L,0,20);
        assertEquals(0,none.totalElements()); assertTrue(none.content().isEmpty());
        // paging and the response shape are unchanged
        var page=contacts.professionals(200L,1,2);
        assertEquals(List.of(11L,10L),page.content().stream().map(p -> p.id()).toList());
        assertEquals(4,page.totalElements()); assertEquals(2,page.totalPages());
        assertEquals(1,page.page()); assertEquals(2,page.size());
        assertEquals("Both Realtor",page.content().get(0).name());
        // the existing active-realtor rules still apply: a revoked role drops 11 from both states
        jdbc.update("INSERT INTO role_grant_events(user_id,role,action) VALUES (11,'realtor','REVOKE')");
        assertEquals(List.of(8L),ids(100L));
        assertEquals(List.of(13L,12L,10L),ids(200L));
    }

    @Test void directoryRejectsAnInvalidOrUnknownProperty() {
        assertThrows(IllegalArgumentException.class,()->contacts.professionals(0L,0,20));
        assertThrows(IllegalArgumentException.class,()->contacts.professionals(-1L,0,20));
        status(HttpStatus.NOT_FOUND,()->contacts.professionals(999L,0,20));
        assertThrows(IllegalArgumentException.class,()->contacts.professionals(100L,0,101));
    }

    @Test void submitRefusesARealtorNotLicensedInThePropertysState() {
        realtorsInSeveralStates();
        jdbc.update("INSERT INTO users(id,keycloak_user_id,first_name,last_name) VALUES "
            + "(14,'inactive','Inactive','Realtor')");
        var inactive=assertThrows(ResponseStatusException.class,()->contacts.submit(7L,about(100,14),"inactive"));
        // AZ-only realtor about a Florida property: the same answer as an inactive realtor
        var azOnly=assertThrows(ResponseStatusException.class,()->contacts.submit(7L,about(100,10),"az-only"));
        assertEquals(HttpStatus.NOT_FOUND,azOnly.getStatusCode());
        assertEquals(inactive.getReason(),azOnly.getReason());
        // FL license expired or rejected, valid only in AZ: refused for Florida
        status(HttpStatus.NOT_FOUND,()->contacts.submit(7L,about(100,12),"expired-fl"));
        status(HttpStatus.NOT_FOUND,()->contacts.submit(7L,about(100,13),"rejected-fl"));
        // FL-only realtor about an Arizona property, and any realtor about a property without a county
        status(HttpStatus.NOT_FOUND,()->contacts.submit(7L,about(200,8),"fl-only"));
        status(HttpStatus.NOT_FOUND,()->contacts.submit(7L,about(300,8),"no-county"));
        assertEquals(0,count("property_contact_requests")); assertEquals(0,count("crm_leads"));
        // a realtor licensed in both states can be contacted about either property
        assertTrue(contacts.submit(7L,about(100,11),"both-fl").created());
        assertTrue(contacts.submit(7L,about(200,11),"both-az").created());
        assertTrue(contacts.submit(7L,about(200,12),"expired-fl-az").created());
        assertEquals(3,count("property_contact_requests"));
    }

    // ---- Ranking by service area, then answered share, closed deals and ID ----

    private int contactKeys;

    /**
     * Property 100 in Wakulla (FIPS 12129), address ZIP 32327 (stored as ZIP+4). 32346 is another Wakulla ZIP, 32344
     * lies in Jefferson (12065) only.
     */
    private void wakulla() {
        jdbc.update("UPDATE counties SET fips_code='12129' WHERE id=10");
        jdbc.update("INSERT INTO counties VALUES(11,1,'12065')");
        jdbc.update("INSERT INTO zcta_boundaries(zcta,state_code,county_fips5s) VALUES "
            + "('32327','FL','{12129}'),('32346','FL','{12129}'),('32344','FL','{12065}')");
        jdbc.update("UPDATE addresses SET zip=' 32327-1234 ' WHERE property_id=100");
    }
    /** An active realtor licensed in Florida, serving the given ZIPs. */
    private void realtor(long id, String... zips) {
        jdbc.update("INSERT INTO users(id,keycloak_user_id,first_name,last_name) VALUES(?,?,?,?)", id, "kc-" + id,
            "R" + id, "Agent");
        jdbc.update("INSERT INTO realtor_license_verifications(user_id,status) VALUES(?,'VERIFIED')", id);
        for (String zip : zips) jdbc.update("INSERT INTO realtor_service_zips(user_id,zcta) VALUES(?,?)", id, zip);
    }
    private List<ProfessionalMatch> matches(Long propertyId) {
        return contacts.professionals(propertyId,0,20).content().stream().map(p -> p.match()).toList();
    }
    /**
     * A contact request to the realtor submitted {@code hoursAgo} hours ago. The system's own lead activities are moved
     * to one minute after the submission; with {@code answerType}, the realtor also wrote that activity on the lead
     * {@code answerAfterHours} hours after the submission.
     */
    private void contact(long realtor, long hoursAgo, String answerType, long answerAfterHours) {
        var request = contacts.submit(7L,about(100,realtor),"rank-" + (++contactKeys)).request();
        Instant submitted = Instant.now().minus(java.time.Duration.ofHours(hoursAgo));
        jdbc.update("UPDATE property_contact_requests SET submitted_at=? WHERE id=?",
            java.sql.Timestamp.from(submitted), request.id());
        jdbc.update("UPDATE crm_activities SET created_at=? WHERE subject_type='LEAD' AND subject_id=?",
            java.sql.Timestamp.from(submitted.plusSeconds(60)), request.leadId());
        if (answerType != null)
            jdbc.update("INSERT INTO crm_activities(user_id,client_id,subject_type,subject_id,activity_type,"
                + "description,created_at) SELECT user_id,client_id,'LEAD',id,?,'answer',? FROM crm_leads WHERE id=?",
                answerType,
                java.sql.Timestamp.from(submitted.plus(java.time.Duration.ofHours(answerAfterHours))),
                request.leadId());
    }
    /** A CRM deal of the realtor, closed {@code daysAgo} days ago, or still open when null. */
    private void deal(long realtor, Integer daysAgo) {
        Long client = jdbc.queryForObject("INSERT INTO crm_clients(user_id,name,email) VALUES(?,?,?) RETURNING id",
            Long.class, realtor, "Buyer", "buyer" + (++contactKeys) + "@example.com");
        jdbc.update("INSERT INTO crm_transactions(user_id,client_id,property_id,title,stage,closed_at) "
            + "VALUES(?,?,100,'Deal',?,?)",
            realtor, client, daysAgo == null ? "OFFER" : "CLOSED",
            daysAgo == null ? null : java.sql.Timestamp.from(Instant.now().minus(java.time.Duration.ofDays(daysAgo))));
    }

    @Test void rankingListsZipThenCountyThenStateRealtors() {
        wakulla();
        realtor(21,"32344");          // Jefferson only: STATE
        realtor(22,"32346");          // another Wakulla ZIP: COUNTY
        realtor(23,"32344","32327");  // the property's ZIP, among others: ZIP
        // 8 serves no ZIP: STATE; the newer 21 comes first only by ID, as neither has any history
        assertEquals(List.of(23L,22L,21L,8L),ids(100L));
        assertEquals(List.of(ProfessionalMatch.ZIP,ProfessionalMatch.COUNTY,ProfessionalMatch.STATE,
            ProfessionalMatch.STATE),matches(100L));
        // without a property there is nothing to rank against: newest first, no match
        assertEquals(List.of(23L,22L,21L,8L),ids(null));
        assertTrue(matches(null).stream().allMatch(m -> m == null));
    }

    @Test void rankingFallsBackToTheCountyThenTheStateWithoutAKnownZip() {
        wakulla();
        realtor(22,"32346"); realtor(23,"32327"); realtor(24,"32344");
        // a ZIP that is no known ZIP area: 23's ZIP lies in Wakulla, so 23 is a COUNTY realtor like 22
        jdbc.update("UPDATE addresses SET zip='99999' WHERE property_id=100");
        assertEquals(List.of(23L,22L,24L,8L),ids(100L));
        assertEquals(List.of(ProfessionalMatch.COUNTY,ProfessionalMatch.COUNTY,ProfessionalMatch.STATE,
            ProfessionalMatch.STATE),matches(100L));
        // no ZIP at all, then no address at all: the same
        jdbc.update("UPDATE addresses SET zip=NULL WHERE property_id=100");
        assertEquals(List.of(23L,22L,24L,8L),ids(100L));
        jdbc.update("DELETE FROM addresses WHERE property_id=100");
        assertEquals(List.of(ProfessionalMatch.COUNTY,ProfessionalMatch.COUNTY,ProfessionalMatch.STATE,
            ProfessionalMatch.STATE),matches(100L));
        // a county without a FIPS code: only the state is known
        jdbc.update("UPDATE counties SET fips_code=NULL WHERE id=10");
        assertEquals(List.of(24L,23L,22L,8L),ids(100L));
        assertTrue(matches(100L).stream().allMatch(m -> m == ProfessionalMatch.STATE));
    }

    @Test void rankingOrdersAGroupByTheShareAnsweredWithin24Hours() {
        for (long id : List.of(30L,31L,32L,33L,34L,35L,36L)) realtor(id);
        contact(32,72,"NOTE_ADDED",2); contact(32,48,"LEAD_STAGE_CHANGED",23);          // 2 of 2: 100%
        contact(31,72,"LEAD_UPDATED",1); contact(31,96,null,0);                         // 1 of 2: 50%
        contact(35,72,null,0);                // only the system's LEAD_CREATED, a minute later: 0%
        contact(34,72,"NOTE_ADDED",25);       // answered too late: 0%
        contact(36,24*100,"NOTE_ADDED",1);    // older than 90 days: not counted, so no history
        contact(30,2,null,0);                 // 2 hours ago, still time to answer: not counted, so no history
        // 33 and 8 never had a request; every realtor without history comes after the others, newest first
        assertEquals(List.of(32L,31L,35L,34L,36L,33L,30L,8L),ids(100L));
        // the share decides before the deals: 8's closed deals do not lift it above any realtor with history
        deal(8,10); deal(8,20);
        assertEquals(List.of(32L,31L,35L,34L,8L,36L,33L,30L),ids(100L));
    }

    @Test void rankingBreaksTiesByClosedDealsOfTheLast12MonthsThenId() {
        realtor(41); realtor(42); realtor(43);
        deal(41,10); deal(41,300);            // two closed in the last 12 months
        deal(43,30);                          // one
        deal(42,400); deal(42,null);          // one closed 13 months ago, one still open: none counted
        assertEquals(List.of(41L,43L,42L,8L),ids(100L));
    }

    @Test void rankingPagesAreStableAndDoNotOverlap() {
        wakulla();
        realtor(51,"32327"); realtor(52,"32327"); realtor(53,"32346"); realtor(54); realtor(55,"32344");
        contact(51,30,"NOTE_ADDED",1);
        List<Long> all=ids(100L);
        assertEquals(List.of(51L,52L,53L,55L,54L,8L),all);
        List<Long> paged=new java.util.ArrayList<>();
        for (int page=0; page<3; page++) {
            var result=contacts.professionals(100L,page,2);
            assertEquals(6,result.totalElements()); assertEquals(3,result.totalPages());
            result.content().forEach(p -> paged.add(p.id()));
        }
        assertEquals(all,paged);
        assertEquals(all,ids(100L));
    }

    // Full names only, and the license that qualifies the realtor

    @Test void realtorWithoutAFullNameIsNeitherListedNorContactable() {
        String[][] incomplete = {{"Realtor", null}, {"Realtor", "  "}, {null, "Eight"}, {"", "Eight"}, {null, null}};
        for (String[] name : incomplete) {
            jdbc.update("UPDATE users SET first_name=?, last_name=? WHERE id=8", name[0], name[1]);
            var directory = contacts.professionals(0, 20);
            assertEquals(0, directory.totalElements(), "first=" + name[0] + " last=" + name[1]);
            assertTrue(directory.content().isEmpty());
            assertTrue(contacts.professionals(100L, 0, 20).content().isEmpty());
            status(HttpStatus.NOT_FOUND, () -> contacts.submit(7L, request(), "no-name"));
        }
        assertEquals(0, count("property_contact_requests"));
        // spaces around the names are trimmed; a full name lists and contacts the realtor again
        jdbc.update("UPDATE users SET first_name='  Ann ', last_name=' Agent  ' WHERE id=8");
        assertEquals("Ann Agent", contacts.professionals(0, 20).content().get(0).name());
        assertTrue(contacts.submit(7L, request(), "full-name").created());
    }

    @Test void directoryShowsTheBrokerageAndTheLicense() {
        jdbc.update("UPDATE realtor_license_verifications SET brokerage_name='Sunshine Realty LLC' WHERE user_id=8");
        var row = contacts.professionals(0, 20).content().get(0);
        assertEquals(8L, row.id());
        assertEquals("Sunshine Realty LLC", row.brokerageName());
        assertEquals("VERIFIED", row.licenseStatus());
        assertEquals("FL", row.licensingState());
        assertEquals(today().plusDays(30), row.licenseExpirationDate());
        // no brokerage given: null, the rest unchanged
        jdbc.update("UPDATE realtor_license_verifications SET brokerage_name=NULL, license_expiration_date=NULL");
        var plain = contacts.professionals(0, 20).content().get(0);
        assertNull(plain.brokerageName()); assertNull(plain.licenseExpirationDate());
        assertEquals("VERIFIED", plain.licenseStatus()); assertEquals("FL", plain.licensingState());
    }

    @Test void directoryShowsThePropertysStateLicenseOrTheOneThatLastsLongest() {
        realtorsInSeveralStates();
        jdbc.update("UPDATE realtor_license_verifications SET brokerage_name='Florida Homes'"
            + " WHERE user_id=11 AND licensing_state='FL'");
        jdbc.update("UPDATE realtor_license_verifications SET brokerage_name='Desert Realty'"
            + " WHERE user_id=11 AND licensing_state='AZ'");
        // a Florida property: 11's FL license, even though the AZ one lasts longer
        var florida = row(contacts.professionals(100L, 0, 20).content(), 11L);
        assertEquals("FL", florida.licensingState()); assertEquals("Florida Homes", florida.brokerageName());
        assertEquals(today(), florida.licenseExpirationDate());
        // an Arizona property: the AZ license
        var arizona = row(contacts.professionals(200L, 0, 20).content(), 11L);
        assertEquals("AZ", arizona.licensingState()); assertEquals("Desert Realty", arizona.brokerageName());
        // no property: the license that lasts longest (no expiration date beats any date)
        assertEquals("AZ", row(contacts.professionals(0, 20).content(), 11L).licensingState());
        // 12's expired FL license and 13's rejected FL license are never shown
        assertEquals("AZ", row(contacts.professionals(0, 20).content(), 12L).licensingState());
        assertEquals("AZ", row(contacts.professionals(0, 20).content(), 13L).licensingState());
        // two dated licenses: the later date; the same date: the newest submission
        jdbc.update("UPDATE realtor_license_verifications SET license_expiration_date=?"
            + " WHERE user_id=11 AND licensing_state='AZ'",
            today().plusDays(400));
        jdbc.update("UPDATE realtor_license_verifications SET license_expiration_date=?"
            + " WHERE user_id=11 AND licensing_state='FL'",
            today().plusDays(900));
        assertEquals("FL", row(contacts.professionals(0, 20).content(), 11L).licensingState());
        jdbc.update("UPDATE realtor_license_verifications SET license_expiration_date=? WHERE user_id=11",
            today().plusDays(900));
        assertEquals("AZ", row(contacts.professionals(0, 20).content(), 11L).licensingState());
    }

    private com.geointelli.ai.property.service.dto.ContactProfessionalDTO row(
            List<com.geointelli.ai.property.service.dto.ContactProfessionalDTO> rows, long id) {
        return rows.stream().filter(p -> p.id() == id).findFirst().orElseThrow();
    }
}
