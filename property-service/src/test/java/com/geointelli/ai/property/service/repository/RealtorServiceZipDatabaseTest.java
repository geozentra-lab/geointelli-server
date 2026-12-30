package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.jdbc.JdbcTest;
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

import com.geointelli.ai.property.service.dto.RealtorServiceZipDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsRequest;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionDTO;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionsDTO;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.RealtorServiceZipService;
import com.geointelli.ai.property.service.service.impl.RealtorServiceZipServiceImpl;

/**
 * SCRUM-251 on real PostgreSQL: the V74 table, the county expansion against {@code zcta_boundaries.county_fips5s},
 * the license and revocation rules of the active flag, the replace transaction, and the suggestions (deals, target
 * counties and leads). Opt-in: start a throwaway
 * PostgreSQL on 127.0.0.1 with database service_zips_test and trust login, then run with
 * {@code -Dservice.zips.test.url=jdbc:postgresql://127.0.0.1:<port>/service_zips_test}. The tables the rules read are
 * reduced to the columns they use; zcta_boundaries has no geometry, so PostGIS is not needed.
 */
@JdbcTest(properties = {
    "spring.datasource.url=${service.zips.test.url:jdbc:postgresql://127.0.0.1:55449/service_zips_test}",
    "spring.datasource.username=service_zips_test", "spring.datasource.password=",
    "spring.datasource.driver-class-name=org.postgresql.Driver", "spring.flyway.enabled=false"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@EnabledIfSystemProperty(named = "service.zips.test.url",
    matches = "jdbc:postgresql://127\\.0\\.0\\.1:.*?/service_zips_test")
@Import({ JdbcRealtorServiceZipRepository.class, RealtorServiceZipServiceImpl.class })
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RealtorServiceZipDatabaseTest {

    private static final long FL_ONLY = 1, FL_AND_AZ = 2, NO_LICENSE = 3, REJECTED_ONLY = 4;
    private static final long HAMILTON = 10, SUWANNEE = 11, MARICOPA = 20, NO_FIPS = 30, NO_ZIP_AREAS = 31;

    @Autowired RealtorServiceZipService service;
    @Autowired JdbcTemplate jdbc;
    @MockBean CurrentUserService currentUser;

    @BeforeAll
    void schema() throws Exception {
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            String url = connection.getMetaData().getURL();
            assertTrue(url.startsWith("jdbc:postgresql://127.0.0.1:") && url.endsWith("/service_zips_test"), url);
        }
        jdbc.execute("DROP TABLE IF EXISTS crm_leads, crm_transactions, addresses, properties, user_target_counties,"
                + " realtor_service_zips, zcta_boundaries, counties, states, role_grant_events,"
                + " realtor_license_verifications, users");
        jdbc.execute("CREATE TABLE users (id BIGINT PRIMARY KEY, keycloak_user_id VARCHAR(64) NOT NULL)");
        jdbc.execute("""
                CREATE TABLE realtor_license_verifications (id BIGSERIAL PRIMARY KEY,
                    user_id BIGINT NOT NULL REFERENCES users(id), status VARCHAR(20) NOT NULL,
                    licensing_state CHAR(2) NOT NULL, license_expiration_date DATE)""");
        jdbc.execute("""
                CREATE TABLE role_grant_events (id BIGSERIAL PRIMARY KEY, user_id BIGINT NOT NULL REFERENCES users(id),
                    role VARCHAR(20) NOT NULL, action VARCHAR(10) NOT NULL)""");
        jdbc.execute("CREATE TABLE states (id BIGINT PRIMARY KEY, code CHAR(2) NOT NULL)");
        jdbc.execute("""
                CREATE TABLE counties (id BIGINT PRIMARY KEY, name VARCHAR(100) NOT NULL,
                    state_id BIGINT NOT NULL REFERENCES states(id), fips_code CHAR(5) UNIQUE)""");
        jdbc.execute("""
                CREATE TABLE zcta_boundaries (id BIGSERIAL PRIMARY KEY, zcta CHAR(5) NOT NULL,
                    state_code CHAR(2) NOT NULL, county_fips5s VARCHAR(5)[] NOT NULL,
                    CONSTRAINT uq_zcta_boundaries_zcta UNIQUE (zcta))""");
        jdbc.execute("CREATE INDEX idx_zcta_boundaries_counties ON zcta_boundaries USING GIN (county_fips5s)");
        try (Connection connection = jdbc.getDataSource().getConnection()) {
            ScriptUtils.executeSqlScript(connection,
                    new ClassPathResource("db/migration/V74__add_realtor_service_zips.sql"));
        }
        // The tables the suggestions read, reduced to the columns they use.
        jdbc.execute("""
                CREATE TABLE user_target_counties (user_id BIGINT NOT NULL REFERENCES users(id),
                    position INTEGER NOT NULL, county_id BIGINT NOT NULL REFERENCES counties(id),
                    PRIMARY KEY (user_id, position))""");
        jdbc.execute("CREATE TABLE properties (id BIGINT PRIMARY KEY)");
        jdbc.execute("""
                CREATE TABLE addresses (id BIGSERIAL PRIMARY KEY,
                    property_id BIGINT NOT NULL UNIQUE REFERENCES properties(id), zip VARCHAR(20))""");
        jdbc.execute("""
                CREATE TABLE crm_transactions (id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL REFERENCES users(id),
                    property_id BIGINT NOT NULL REFERENCES properties(id), title VARCHAR(160) NOT NULL,
                    stage VARCHAR(30) NOT NULL, updated_at TIMESTAMP NOT NULL)""");
        jdbc.execute("""
                CREATE TABLE crm_leads (id BIGINT PRIMARY KEY, user_id BIGINT NOT NULL REFERENCES users(id),
                    property_id BIGINT REFERENCES properties(id), title VARCHAR(160) NOT NULL,
                    stage VARCHAR(20) NOT NULL, updated_at TIMESTAMP NOT NULL)""");
    }

    @BeforeEach
    void data() {
        jdbc.execute("TRUNCATE crm_leads, crm_transactions, addresses, properties, user_target_counties,"
                + " realtor_service_zips, zcta_boundaries, counties, states, role_grant_events,"
                + " realtor_license_verifications, users RESTART IDENTITY CASCADE");
        jdbc.update("INSERT INTO users VALUES (1, 'kc-1'), (2, 'kc-2'), (3, 'kc-3'), (4, 'kc-4')");
        jdbc.update("INSERT INTO states VALUES (1, 'FL'), (2, 'AZ'), (3, 'GA')");
        jdbc.update("""
                INSERT INTO counties VALUES (10, 'Hamilton', 1, '12047'), (11, 'Suwannee', 1, '12121'),
                    (20, 'Maricopa', 2, '04013'), (30, 'No Fips', 1, NULL), (31, 'No Zip Areas', 1, '12999'),
                    (40, 'Echols', 3, '13101'), (50, 'Miami-Dade', 1, '12086'), (41, 'Fulton', 3, '13121')""");
        // 32096 lies in both Florida counties; 31631 is a Georgia ZIP that reaches into Hamilton.
        jdbc.update("""
                INSERT INTO zcta_boundaries (zcta, state_code, county_fips5s) VALUES
                    ('32052', 'FL', '{12047}'), ('32096', 'FL', '{12047,12121}'), ('32060', 'FL', '{12121}'),
                    ('31631', 'GA', '{13101,12047}'), ('85004', 'AZ', '{04013}'), ('85003', 'AZ', '{04013}'),
                    ('33131', 'FL', '{12086}'), ('33139', 'FL', '{12086}'), ('30303', 'GA', '{13121}')""");
        license(FL_ONLY, "VERIFIED", "FL", null);
        license(FL_AND_AZ, "VERIFIED", "FL", null);
        license(FL_AND_AZ, "VERIFIED", "AZ", LocalDate.now(ZoneOffset.UTC).plusYears(1));
        license(REJECTED_ONLY, "REJECTED", "FL", null);
        license(REJECTED_ONLY, "VERIFIED", "FL", LocalDate.now(ZoneOffset.UTC).minusDays(1));
    }

    @Test
    void savingCountiesStoresTheirZipsOnceAndSkipsTheGeorgiaZip() {
        RealtorServiceZipsDTO answer = as(FL_ONLY).replaceMine(request(List.of(), List.of(HAMILTON, SUWANNEE)));
        assertEquals(List.of("32052", "32060", "32096"), zips(answer));
        assertEquals(List.of("32052", "32060", "32096"), storedZips(FL_ONLY));
        assertEquals(1, answer.skipped().size());
        assertEquals("31631", answer.skipped().get(0).zip());
        assertEquals("GA", answer.skipped().get(0).stateCode());
        assertEquals(HAMILTON, answer.skipped().get(0).countyId());
        RealtorServiceZipDTO shared = answer.zips().get(2);
        assertEquals("FL", shared.stateCode());
        assertEquals(List.of("Hamilton", "Suwannee"), shared.counties());
        assertTrue(answer.zips().stream().allMatch(RealtorServiceZipDTO::active));
    }

    @Test
    void aFloridaOnlyRealtorCannotSaveAnArizonaZipOrCountyAndKeepsTheOldList() {
        as(FL_ONLY).replaceMine(request(List.of("32052"), List.of()));
        var error = assertThrows(IllegalArgumentException.class,
                () -> as(FL_ONLY).replaceMine(request(List.of("32096", "85004", "99999"), List.of(MARICOPA, NO_FIPS))));
        assertTrue(error.getMessage().contains("85004: in AZ"), error.getMessage());
        assertTrue(error.getMessage().contains("99999: unknown ZIP, or its state's ZIP areas are not loaded yet"),
                error.getMessage());
        assertTrue(error.getMessage().contains("county 20 (Maricopa): in AZ"), error.getMessage());
        assertTrue(error.getMessage().contains("county 30 (No Fips): has no FIPS code"), error.getMessage());
        assertEquals(List.of("32052"), storedZips(FL_ONLY));
    }

    @Test
    void aRealtorLicensedInTwoStatesSavesBoth() {
        RealtorServiceZipsDTO answer = as(FL_AND_AZ).replaceMine(request(List.of("85004"), List.of(HAMILTON)));
        assertEquals(List.of("31631"), answer.skipped().stream().map(s -> s.zip()).toList());
        assertEquals(List.of("32052", "32096", "85004"), storedZips(FL_AND_AZ));
    }

    @Test
    void withoutAVerifiedUnexpiredLicenseItIs409() {
        for (long user : List.of(NO_LICENSE, REJECTED_ONLY)) {
            var error = assertThrows(ResponseStatusException.class,
                    () -> as(user).replaceMine(request(List.of("32052"), List.of())));
            assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
            assertEquals(List.of(), storedZips(user));
        }
    }

    @Test
    void withoutAnyValidLicenseStoredZipsCanBeKeptRemovedAndClearedButNotAdded() {
        as(FL_ONLY).replaceMine(request(List.of("32052", "32096"), List.of()));
        jdbc.update("UPDATE realtor_license_verifications SET license_expiration_date = ? WHERE user_id = 1",
                LocalDate.now(ZoneOffset.UTC).minusDays(1));

        RealtorServiceZipsDTO answer = as(FL_ONLY).replaceMine(request(List.of("32096"), List.of()));
        assertEquals(List.of("32096"), zips(answer));
        assertEquals(Map.of("32096", false), active(FL_ONLY));

        var error = assertThrows(ResponseStatusException.class,
                () -> as(FL_ONLY).replaceMine(request(List.of("32096", "32060"), List.of())));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(List.of("32096"), storedZips(FL_ONLY));

        as(FL_ONLY).replaceMine(request(List.of(), List.of()));
        assertEquals(List.of(), storedZips(FL_ONLY));
    }

    @Test
    void aStoredZipOfAnExpiredStateStaysWhenTheListIsEdited() {
        as(FL_AND_AZ).replaceMine(request(List.of("32052", "85004"), List.of()));
        jdbc.update("UPDATE realtor_license_verifications SET license_expiration_date = ? WHERE user_id = 2"
                + " AND licensing_state = 'AZ'", LocalDate.now(ZoneOffset.UTC).minusDays(1));

        as(FL_AND_AZ).replaceMine(request(List.of("32052", "85004", "32060"), List.of()));
        assertEquals(List.of("32052", "32060", "85004"), storedZips(FL_AND_AZ));
        assertEquals(Map.of("32052", true, "32060", true, "85004", false), active(FL_AND_AZ));

        var error = assertThrows(IllegalArgumentException.class,
                () -> as(FL_AND_AZ).replaceMine(request(List.of("32052", "85004", "85003"), List.of())));
        assertTrue(error.getMessage().contains("85003: in AZ"), error.getMessage());
        assertTrue(!error.getMessage().contains("85004"), error.getMessage());
    }

    @Test
    void aCountyWithoutLoadedZipAreasIs400() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> as(FL_ONLY).replaceMine(request(List.of(), List.of(HAMILTON, NO_ZIP_AREAS))));
        assertTrue(error.getMessage().contains("county 31 (No Zip Areas): no ZIP areas loaded for this county yet"),
                error.getMessage());
        assertTrue(!error.getMessage().contains("county 10 "), error.getMessage());
        assertEquals(List.of(), storedZips(FL_ONLY));
    }

    @Test
    void aZipDoesNotCountForAnAccountWithoutAKeycloakId() {
        as(FL_ONLY).replaceMine(request(List.of("32052"), List.of()));
        assertEquals(Map.of("32052", true), active(FL_ONLY));
        jdbc.update("UPDATE users SET keycloak_user_id = ' ' WHERE id = 1");
        assertEquals(Map.of("32052", false), active(FL_ONLY));
    }

    @Test
    void replacingKeepsTheDateOfKeptZipsAndRemovesDroppedOnes() {
        as(FL_ONLY).replaceMine(request(List.of("32052", "32096"), List.of()));
        jdbc.update("UPDATE realtor_service_zips SET created_at = '2026-01-01T00:00:00Z' WHERE user_id = 1");
        RealtorServiceZipsDTO answer = as(FL_ONLY).replaceMine(request(List.of("32096", "32060"), List.of()));
        Map<String, Instant> added = answer.zips().stream()
                .collect(Collectors.toMap(RealtorServiceZipDTO::zip, RealtorServiceZipDTO::addedAt));
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), added.get("32096"));
        assertTrue(added.get("32060").isAfter(Instant.parse("2026-06-01T00:00:00Z")));
        assertEquals(List.of("32060", "32096"), storedZips(FL_ONLY));
        as(FL_ONLY).replaceMine(request(List.of(), List.of()));
        assertEquals(List.of(), storedZips(FL_ONLY));
    }

    @Test
    void storedZipsStopCountingWhenTheLicenseExpiresOrTheRoleIsRevokedAndCountAgainAfterRenewal() {
        as(FL_AND_AZ).replaceMine(request(List.of("32052", "85004"), List.of()));
        assertEquals(Map.of("32052", true, "85004", true), active(FL_AND_AZ));

        jdbc.update("UPDATE realtor_license_verifications SET license_expiration_date = ? WHERE user_id = 2"
                + " AND licensing_state = 'AZ'", LocalDate.now(ZoneOffset.UTC).minusDays(1));
        assertEquals(Map.of("32052", true, "85004", false), active(FL_AND_AZ));
        assertEquals(List.of("32052", "85004"), storedZips(FL_AND_AZ));

        license(FL_AND_AZ, "VERIFIED", "AZ", LocalDate.now(ZoneOffset.UTC).plusYears(2));
        assertEquals(Map.of("32052", true, "85004", true), active(FL_AND_AZ));

        jdbc.update("INSERT INTO role_grant_events (user_id, role, action) VALUES (2, 'realtor', 'GRANT'),"
                + " (2, 'realtor', 'REVOKE')");
        assertEquals(Map.of("32052", false, "85004", false), active(FL_AND_AZ));
        assertEquals(List.of("32052", "85004"), storedZips(FL_AND_AZ));

        jdbc.update("INSERT INTO role_grant_events (user_id, role, action) VALUES (2, 'realtor', 'GRANT')");
        assertEquals(Map.of("32052", true, "85004", true), active(FL_AND_AZ));
    }

    @Test
    void theTableRefusesUnknownZipsAndFollowsAReloadThatDropsAZip() {
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update("INSERT INTO realtor_service_zips (user_id, zcta) VALUES (1, '00000')"));
        as(FL_ONLY).replaceMine(request(List.of("32052", "32060"), List.of()));
        jdbc.update("DELETE FROM zcta_boundaries WHERE zcta = '32060'");
        assertEquals(List.of("32052"), storedZips(FL_ONLY));
    }

    // Suggestions

    @Test
    void aFloridaRealtorGetsTheMiamiDealZipFirstThenTheTargetCountyZips() {
        targetCounty(FL_ONLY, 0, HAMILTON);
        property(100, "33131-1234");
        deal(500, FL_ONLY, 100, "Brickell condo sale", "UNDER_CONTRACT", "2026-12-01T10:00:00");

        ServiceZipSuggestionsDTO answer = as(FL_ONLY).suggestMine();
        // 31631 is a Georgia ZIP of Hamilton: no Georgia license, so it is not suggested.
        assertEquals(List.of("33131:DEAL", "32052:TARGET_COUNTY", "32096:TARGET_COUNTY"), suggested(answer));
        ServiceZipSuggestionDTO deal = answer.suggestions().get(0);
        assertEquals("FL", deal.stateCode());
        assertEquals(List.of("Miami-Dade"), deal.counties());
        assertEquals(500L, deal.sourceId());
        assertEquals("Deal: Brickell condo sale", deal.reason());
        assertEquals("Target county: Hamilton", answer.suggestions().get(1).reason());
        assertEquals(HAMILTON, answer.suggestions().get(1).sourceId());
        assertEquals(List.of(), storedZips(FL_ONLY));
    }

    @Test
    void aDealInAStateWithoutALicenseIsNotSuggested() {
        property(100, "30303");
        property(101, "85004");
        deal(500, FL_ONLY, 100, "Atlanta sale", "CLOSED", "2026-12-01T10:00:00");
        deal(501, FL_ONLY, 101, "Phoenix sale", "OFFER", "2026-12-02T10:00:00");
        deal(502, FL_AND_AZ, 101, "Phoenix sale", "OFFER", "2026-12-02T10:00:00");
        assertEquals(List.of(), suggested(as(FL_ONLY).suggestMine()));
        assertEquals(List.of("85004:DEAL"), suggested(as(FL_AND_AZ).suggestMine()));
    }

    @Test
    void aRealtorWithNoDataOrNoValidLicenseGetsAnEmptyList() {
        ServiceZipSuggestionsDTO answer = as(FL_ONLY).suggestMine();
        assertEquals(List.of(), answer.suggestions());
        assertEquals(0, answer.count());
        assertEquals(50, answer.limit());

        property(100, "33131");
        deal(500, NO_LICENSE, 100, "Sale", "OFFER", "2026-12-01T10:00:00");
        deal(501, REJECTED_ONLY, 100, "Sale", "OFFER", "2026-12-01T10:00:00");
        targetCounty(NO_LICENSE, 0, HAMILTON);
        assertEquals(List.of(), as(NO_LICENSE).suggestMine().suggestions());
        assertEquals(List.of(), as(REJECTED_ONLY).suggestMine().suggestions());
    }

    @Test
    void dealsComeNewestFirstThenCountiesThenLeadsAndEachZipOnce() {
        targetCounty(FL_ONLY, 0, SUWANNEE);
        targetCounty(FL_ONLY, 1, HAMILTON);
        property(100, "32052");
        property(101, "33131");
        property(102, "33139");
        property(103, "32060");
        deal(500, FL_ONLY, 100, "Older deal", "PROSPECT", "2026-11-01T10:00:00");
        deal(501, FL_ONLY, 101, "Newer deal", "CLOSED", "2026-12-01T10:00:00");
        lead(600, FL_ONLY, 102L, "Miami Beach buyer", "NEW", "2026-12-05T10:00:00");
        lead(601, FL_ONLY, 103L, "Suwannee seller", "QUALIFIED", "2026-12-06T10:00:00");

        // 32052 is a deal ZIP and a Hamilton ZIP; 32060 is a Suwannee ZIP and a lead ZIP; 32096 is in both counties.
        assertEquals(List.of("33131:DEAL", "32052:DEAL", "32060:TARGET_COUNTY", "32096:TARGET_COUNTY",
                "33139:LEAD"), suggested(as(FL_ONLY).suggestMine()));
    }

    @Test
    void cancelledDealsLostLeadsLeadsWithoutAPropertyAndStoredZipsAreLeftOut() {
        as(FL_ONLY).replaceMine(request(List.of("32052"), List.of()));
        property(100, "33131");
        property(101, "33139");
        property(102, "32052");
        deal(500, FL_ONLY, 100, "Cancelled deal", "CANCELLED", "2026-12-01T10:00:00");
        lead(600, FL_ONLY, 101L, "Lost lead", "LOST", "2026-12-01T10:00:00");
        lead(601, FL_ONLY, null, "Lead without a property", "NEW", "2026-12-01T10:00:00");
        deal(501, FL_ONLY, 102, "Deal in a stored ZIP", "OFFER", "2026-12-01T10:00:00");
        assertEquals(List.of(), suggested(as(FL_ONLY).suggestMine()));
    }

    @Test
    void anAddressWithoutAZipOrWithAnUnknownZipGivesNoSuggestion() {
        property(100, null);
        property(101, "99999");
        property(102, "  32060  ");
        deal(500, FL_ONLY, 100, "No ZIP", "OFFER", "2026-12-01T10:00:00");
        deal(501, FL_ONLY, 101, "Unknown ZIP", "OFFER", "2026-12-02T10:00:00");
        lead(600, FL_ONLY, 102L, "Spaces around the ZIP", "NEW", "2026-12-03T10:00:00");
        jdbc.update("INSERT INTO properties VALUES (103)");
        deal(502, FL_ONLY, 103, "No address", "OFFER", "2026-12-04T10:00:00");
        assertEquals(List.of("32060:LEAD"), suggested(as(FL_ONLY).suggestMine()));
    }

    @Test
    void anotherRealtorsDealsLeadsCountiesAndStoredZipsDoNotReachMySuggestions() {
        // Both realtors hold a Florida license; the other one has a stored ZIP, a target county, a deal and a lead.
        as(FL_AND_AZ).replaceMine(request(List.of("33131"), List.of()));
        targetCounty(FL_AND_AZ, 0, HAMILTON);
        property(100, "33139");
        property(101, "32060");
        deal(500, FL_AND_AZ, 100, "Their deal", "OFFER", "2026-12-01T10:00:00");
        lead(600, FL_AND_AZ, 101L, "Their lead", "NEW", "2026-12-02T10:00:00");
        assertEquals(List.of(), suggested(as(FL_ONLY).suggestMine()));

        // My deal in the ZIP the other realtor stored is still suggested to me; my deals never reach their list.
        jdbc.update("INSERT INTO zcta_boundaries (zcta, state_code, county_fips5s) VALUES ('33140', 'FL', '{12086}')");
        property(102, "33131");
        property(103, "33140");
        deal(501, FL_ONLY, 102, "My deal", "OFFER", "2026-12-03T10:00:00");
        deal(502, FL_ONLY, 103, "My other deal", "OFFER", "2026-12-04T10:00:00");
        assertEquals(List.of("33140:DEAL", "33131:DEAL"), suggested(as(FL_ONLY).suggestMine()));
        assertEquals(List.of("33139:DEAL", "32052:TARGET_COUNTY", "32096:TARGET_COUNTY", "32060:LEAD"),
                suggested(as(FL_AND_AZ).suggestMine()));
    }

    @Test
    void atMost50SuggestionsAreGiven() {
        StringBuilder values = new StringBuilder();
        for (int n = 0; n < 60; n++) {
            values.append(n == 0 ? "" : ", ").append("('34").append(100 + n).append("', 'FL', '{12086}')");
        }
        jdbc.update("INSERT INTO zcta_boundaries (zcta, state_code, county_fips5s) VALUES " + values);
        targetCounty(FL_ONLY, 0, 50);
        ServiceZipSuggestionsDTO answer = as(FL_ONLY).suggestMine();
        assertEquals(50, answer.count());
        assertEquals("33131", answer.suggestions().get(0).zip());
    }

    private void targetCounty(long userId, int position, long countyId) {
        jdbc.update("INSERT INTO user_target_counties VALUES (?, ?, ?)", userId, position, countyId);
    }

    private void property(long id, String zip) {
        jdbc.update("INSERT INTO properties VALUES (?)", id);
        jdbc.update("INSERT INTO addresses (property_id, zip) VALUES (?, ?)", id, zip);
    }

    private void deal(long id, long userId, long propertyId, String title, String stage, String updatedAt) {
        jdbc.update("INSERT INTO crm_transactions VALUES (?, ?, ?, ?, ?, CAST(? AS timestamp))", id, userId,
                propertyId, title, stage, updatedAt);
    }

    private void lead(long id, long userId, Long propertyId, String title, String stage, String updatedAt) {
        jdbc.update("INSERT INTO crm_leads VALUES (?, ?, ?, ?, ?, CAST(? AS timestamp))", id, userId, propertyId,
                title, stage, updatedAt);
    }

    private static List<String> suggested(ServiceZipSuggestionsDTO answer) {
        return answer.suggestions().stream().map(s -> s.zip() + ":" + s.source()).toList();
    }

    private RealtorServiceZipService as(long userId) {
        User user = new User();
        user.setId(userId);
        when(currentUser.getCurrentUserEntity()).thenReturn(user);
        return service;
    }

    private Map<String, Boolean> active(long userId) {
        return as(userId).getMine().zips().stream()
                .collect(Collectors.toMap(RealtorServiceZipDTO::zip, RealtorServiceZipDTO::active));
    }

    private void license(long userId, String status, String state, LocalDate expires) {
        jdbc.update("INSERT INTO realtor_license_verifications (user_id, status, licensing_state,"
                + " license_expiration_date) VALUES (?, ?, ?, ?)", userId, status, state, expires);
    }

    private List<String> storedZips(long userId) {
        return jdbc.queryForList("SELECT zcta FROM realtor_service_zips WHERE user_id = ? ORDER BY zcta",
                String.class, userId);
    }

    private static List<String> zips(RealtorServiceZipsDTO answer) {
        return answer.zips().stream().map(RealtorServiceZipDTO::zip).toList();
    }

    private static RealtorServiceZipsRequest request(List<String> zips, List<Long> counties) {
        return new RealtorServiceZipsRequest(zips, counties);
    }
}
