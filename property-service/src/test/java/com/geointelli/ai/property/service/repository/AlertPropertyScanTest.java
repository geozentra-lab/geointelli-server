package com.geointelli.ai.property.service.repository;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.StateDTO;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.impl.PropertySearchServiceImpl;
import com.geointelli.ai.property.service.service.impl.RecordedStatements;

/** Executes the real Criteria ID query across more than one user-facing result page. */
@DataJpaTest(showSql=false,properties={"spring.datasource.url=jdbc:h2:mem:alert-property-scan;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
    "spring.jpa.hibernate.ddl-auto=none","spring.flyway.enabled=false",
    "spring.jpa.properties.hibernate.session_factory.statement_inspector="
        +"com.geointelli.ai.property.service.service.impl.RecordedStatements"})
@AutoConfigureTestDatabase(replace=AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import(PropertySearchServiceImpl.class)
class AlertPropertyScanTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired PropertySearchServiceImpl search;
    @MockBean PropertySearchValidationService validation;
    @MockBean LocationService locationService;
    @MockBean PlaceSearchReader places;
    @BeforeEach void setup() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS states(id BIGINT PRIMARY KEY, code VARCHAR, name VARCHAR)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS counties(id BIGINT PRIMARY KEY, name VARCHAR, state_id BIGINT)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS properties(id BIGINT PRIMARY KEY, county_id BIGINT, bedroom_count NUMERIC)");
        jdbc.execute("CREATE TABLE IF NOT EXISTS addresses(id BIGINT PRIMARY KEY, property_id BIGINT, city VARCHAR)");
        jdbc.update("INSERT INTO states VALUES(1,'FL','Florida')");
        jdbc.update("INSERT INTO counties VALUES(31,'Miami-Dade',1)");
        StateDTO florida = new StateDTO(); florida.setId(1L); florida.setCode("FL"); florida.setName("Florida");
        org.mockito.Mockito.when(locationService.requireState("fl")).thenReturn(florida);
        org.mockito.Mockito.when(places.countyIdsOfState(1L)).thenReturn(List.of(31L));
        for(long id=1;id<=205;id++) {
            jdbc.update("INSERT INTO properties VALUES(?,31,?)",id,id%2==0 ? 3 : 1);
            jdbc.update("INSERT INTO addresses VALUES(?,?,'Miami')",id,id);
        }
    }
    @Test void keysetScanIgnoresUserPaginationAndSortButPreservesFilters() {
        PropertySearchRequest request=new PropertySearchRequest();
        request.setCountyId(31L); request.setState("fl"); request.setCity("miami");
        request.setMinBedrooms(new BigDecimal("2")); request.setSize(1); request.setPage(20);
        request.setSortBy("bedrooms"); request.setDirection("desc");
        List<Long> first=search.findMatchingIds(request,0,100);
        assertEquals(100,first.size()); assertEquals(2L,first.get(0)); assertEquals(200L,first.get(99));
        assertEquals(List.of(202L,204L),search.findMatchingIds(request,200,100));
        assertEquals(List.of(),search.findMatchingIds(request,204,100));
    }
    @Test void invalidCursorAndUnboundedBatchAreRejected() {
        assertThrows(IllegalArgumentException.class,()->search.findMatchingIds(new PropertySearchRequest(),-1,100));
        assertThrows(IllegalArgumentException.class,()->search.findMatchingIds(new PropertySearchRequest(),0,1001));
    }
    @Test void stateFilterKeepsOnlyThatStatesProperties() {
        jdbc.update("INSERT INTO states VALUES(2,'GA','Georgia')");
        jdbc.update("INSERT INTO counties VALUES(40,'Fulton',2)");
        jdbc.update("INSERT INTO properties VALUES(900,40,3)");
        jdbc.update("INSERT INTO addresses VALUES(900,900,'Atlanta')");
        PropertySearchRequest everyState=new PropertySearchRequest();
        PropertySearchRequest florida=new PropertySearchRequest(); florida.setState("fl");
        assertEquals(206,search.findMatchingIds(everyState,0,1000).size());
        RecordedStatements.SQL.clear();
        List<Long> floridaIds=search.findMatchingIds(florida,0,1000);
        assertEquals(205,floridaIds.size()); assertFalse(floridaIds.contains(900L));
        // SCRUM-227: a state is compared with properties.county_id itself, so PostgreSQL estimates its share from
        // that column; through the joined states or counties row it read the whole table for Florida
        assertEquals(1,RecordedStatements.SQL.size());
        assertTrue(RecordedStatements.SQL.get(0).matches("(?s).*\\bp1_0\\.county_id in ?\\(.*"),
            RecordedStatements.SQL.get(0));
    }
    @Test void stateWithoutCountiesMatchesNothing() {
        StateDTO wyoming = new StateDTO(); wyoming.setId(3L); wyoming.setCode("WY"); wyoming.setName("Wyoming");
        org.mockito.Mockito.when(locationService.requireState("wy")).thenReturn(wyoming);
        org.mockito.Mockito.when(places.countyIdsOfState(3L)).thenReturn(List.of());
        PropertySearchRequest request=new PropertySearchRequest(); request.setState("wy");
        assertEquals(List.of(),search.findMatchingIds(request,0,100));
    }
    @Test void unknownStateIsRefusedBySearchButMatchesNothingInBackgroundRuns() {
        org.mockito.Mockito.when(locationService.requireState("ZZ"))
            .thenThrow(new IllegalArgumentException("Unknown state: ZZ"));
        PropertySearchRequest request=new PropertySearchRequest(); request.setState("ZZ");
        assertEquals("Unknown state: ZZ",assertThrows(IllegalArgumentException.class,()->search.search(request)).getMessage());
        assertEquals(List.of(),search.findMatchingIds(request,0,100));
        assertEquals(0,search.countMatchesUpTo(request,10));
    }
    /** SCRUM-245: the alert limit counts with the same filters as the scan and stops at the cap. */
    @Test void cappedCountUsesTheScanFiltersAndStopsAtTheCap() {
        PropertySearchRequest request=new PropertySearchRequest();
        request.setCountyId(31L); request.setState("fl"); request.setCity("miami");
        request.setMinBedrooms(new BigDecimal("2")); request.setSize(1); request.setPage(20);
        // 102 matches: the even IDs 2 to 204
        assertEquals(102,search.countMatchesUpTo(request,1000));
        assertEquals(102,search.countMatchesUpTo(request,102));
        assertEquals(101,search.countMatchesUpTo(request,101));
        assertEquals(205,search.countMatchesUpTo(new PropertySearchRequest(),100_001));
        assertThrows(IllegalArgumentException.class,()->search.countMatchesUpTo(request,0));
        assertThrows(IllegalArgumentException.class,()->search.countMatchesUpTo(request,100_002));
    }
}
