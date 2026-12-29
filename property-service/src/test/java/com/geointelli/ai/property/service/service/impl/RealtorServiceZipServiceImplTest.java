package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.RealtorServiceZipsDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsRequest;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionDTO;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionsDTO;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.enums.ServiceZipSuggestionSource;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.CountyRow;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.CountyZipRow;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.ServiceZipRow;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.SuggestionRow;
import com.geointelli.ai.property.service.service.CurrentUserService;

/** SCRUM-251 and SCRUM-253: the PUT rules and the suggestions of the service ZIPs, with the database replaced by a mock. */
class RealtorServiceZipServiceImplTest {

    private static final long ME = 7L;

    private JdbcRealtorServiceZipRepository repository;
    private RealtorServiceZipServiceImpl service;

    @BeforeEach
    void setUp() {
        repository = mock(JdbcRealtorServiceZipRepository.class);
        CurrentUserService currentUser = mock(CurrentUserService.class);
        User me = new User();
        me.setId(ME);
        when(currentUser.getCurrentUserEntity()).thenReturn(me);
        service = new RealtorServiceZipServiceImpl(repository, currentUser);
        when(repository.licensedStates(eq(ME), any())).thenReturn(Set.of("FL"));
        when(repository.statesOfZips(anyCollection())).thenReturn(Map.of());
        when(repository.counties(anyCollection())).thenReturn(Map.of());
        when(repository.zipsOfCounties(anyCollection())).thenReturn(List.of());
        when(repository.findForUser(anyLong(), any())).thenReturn(List.of());
        when(repository.storedZips(ME)).thenReturn(Set.of());
    }

    @Test
    void aRealtorWithoutAValidLicenseGets409AndNothingIsWritten() {
        when(repository.licensedStates(eq(ME), any())).thenReturn(Set.of());
        var error = assertThrows(ResponseStatusException.class,
                () -> service.replaceMine(new RealtorServiceZipsRequest(List.of("33101"), null)));
        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(RealtorServiceZipServiceImpl.NO_LICENSE, error.getReason());
        verify(repository, never()).replace(anyLong(), anyCollection());
    }

    @Test
    void withoutAValidLicenseAddingAZipOrACountyIs409EvenWhenStoredZipsAreKept() {
        when(repository.licensedStates(eq(ME), any())).thenReturn(Set.of());
        when(repository.storedZips(ME)).thenReturn(Set.of("33101"));
        for (RealtorServiceZipsRequest request : List.of(
                new RealtorServiceZipsRequest(List.of("33101", "33130"), null),
                new RealtorServiceZipsRequest(List.of("33101"), List.of(1L)))) {
            var error = assertThrows(ResponseStatusException.class, () -> service.replaceMine(request));
            assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        }
        verify(repository, never()).replace(anyLong(), anyCollection());
    }

    @Test
    void withoutAValidLicenseStoredZipsCanBeKeptOrRemoved() {
        when(repository.licensedStates(eq(ME), any())).thenReturn(Set.of());
        when(repository.storedZips(ME)).thenReturn(Set.of("33101", "33130"));
        service.replaceMine(new RealtorServiceZipsRequest(List.of("33130"), null));
        assertEquals(List.of("33130"), stored());
        verify(repository).statesOfZips(Set.of());
    }

    @Test
    void withoutAValidLicenseAnEmptyBodyClearsTheList() {
        when(repository.licensedStates(eq(ME), any())).thenReturn(Set.of());
        when(repository.storedZips(ME)).thenReturn(Set.of("33101"));
        service.replaceMine(new RealtorServiceZipsRequest(null, null));
        assertEquals(List.of(), stored());
    }

    @Test
    void aStoredZipOfAStateWithoutALicenseIsKeptWhileNewZipsAreAdded() {
        when(repository.storedZips(ME)).thenReturn(Set.of("85004"));
        when(repository.statesOfZips(Set.of("33101"))).thenReturn(Map.of("33101", "FL"));
        service.replaceMine(new RealtorServiceZipsRequest(List.of("85004", "33101"), null));
        assertEquals(List.of("33101", "85004"), stored());
        verify(repository).statesOfZips(Set.of("33101"));
    }

    @Test
    void aStoredCountyZipOfAStateWithoutALicenseIsKeptNotSkipped() {
        when(repository.storedZips(ME)).thenReturn(Set.of("31631"));
        when(repository.counties(anyCollection())).thenReturn(Map.of(1L, new CountyRow(1, "Hamilton", "FL", "12047")));
        when(repository.zipsOfCounties(anyCollection())).thenReturn(List.of(
                new CountyZipRow(1, "31631", "GA"), new CountyZipRow(1, "32052", "FL")));
        RealtorServiceZipsDTO answer = service.replaceMine(new RealtorServiceZipsRequest(null, List.of(1L)));
        assertEquals(List.of("31631", "32052"), stored());
        assertEquals(List.of(), answer.skipped());
    }

    @Test
    void theListIsLockedBeforeItIsReadAndReplaced() {
        when(repository.statesOfZips(anyCollection())).thenReturn(Map.of("33101", "FL"));
        service.replaceMine(new RealtorServiceZipsRequest(List.of("33101"), null));
        InOrder order = inOrder(repository);
        order.verify(repository).lockOwner(ME);
        order.verify(repository).storedZips(ME);
        order.verify(repository).replace(eq(ME), anyCollection());
    }

    @Test
    void aCountyWithoutLoadedZipAreasIs400AndNothingIsWritten() {
        when(repository.counties(anyCollection())).thenReturn(Map.of(
                1L, new CountyRow(1, "Hamilton", "FL", "12047"),
                5L, new CountyRow(5, "Harris", "TX", "48201")));
        when(repository.licensedStates(eq(ME), any())).thenReturn(Set.of("FL", "TX"));
        when(repository.zipsOfCounties(anyCollection())).thenReturn(List.of(new CountyZipRow(1, "32052", "FL")));
        var error = assertThrows(IllegalArgumentException.class,
                () -> service.replaceMine(new RealtorServiceZipsRequest(List.of("77002"), List.of(1L, 5L))));
        String message = error.getMessage();
        assertTrue(message.contains("county 5 (Harris): no ZIP areas loaded for this county yet"), message);
        assertTrue(message.contains("77002: unknown ZIP, or its state's ZIP areas are not loaded yet"), message);
        assertTrue(!message.contains("county 1 "), message);
        verify(repository, never()).replace(anyLong(), anyCollection());
    }

    @Test
    void aFloridaOnlyRealtorSavesFloridaZipsOnce() {
        when(repository.statesOfZips(anyCollection())).thenReturn(Map.of("33101", "FL", "33130", "FL"));
        service.replaceMine(new RealtorServiceZipsRequest(List.of("33130", "33101", "33130"), null));
        assertEquals(List.of("33101", "33130"), stored());
    }

    @Test
    void every400NamesAllInvalidEntriesAndWritesNothing() {
        when(repository.statesOfZips(anyCollection())).thenReturn(Map.of("33101", "FL", "85004", "AZ"));
        when(repository.counties(anyCollection())).thenReturn(Map.of(
                20L, new CountyRow(20, "Maricopa", "AZ", "04013"),
                30L, new CountyRow(30, "Nowhere", "FL", null)));
        var error = assertThrows(IllegalArgumentException.class, () -> service.replaceMine(
                new RealtorServiceZipsRequest(List.of("33101", "85004", "00000"), List.of(20L, 30L, 99L))));
        String message = error.getMessage();
        assertTrue(message.startsWith("Invalid service area: "), message);
        assertTrue(message.contains("85004: in AZ, where you hold no verified, unexpired license"), message);
        assertTrue(message.contains("00000: unknown ZIP, or its state's ZIP areas are not loaded yet"), message);
        assertTrue(message.contains("county 20 (Maricopa): in AZ"), message);
        assertTrue(message.contains("county 30 (Nowhere): has no FIPS code"), message);
        assertTrue(message.contains("county 99: not found"), message);
        assertTrue(!message.contains("33101"), message);
        verify(repository, never()).replace(anyLong(), anyCollection());
    }

    @Test
    void aCountyAddsItsZipsOnceAndSkipsThoseOfUnlicensedStates() {
        when(repository.counties(anyCollection())).thenReturn(Map.of(
                1L, new CountyRow(1, "Hamilton", "FL", "12047"),
                2L, new CountyRow(2, "Suwannee", "FL", "12121")));
        when(repository.zipsOfCounties(anyCollection())).thenReturn(List.of(
                new CountyZipRow(1, "31631", "GA"), new CountyZipRow(1, "32052", "FL"),
                new CountyZipRow(1, "32096", "FL"), new CountyZipRow(2, "32096", "FL"),
                new CountyZipRow(2, "31631", "GA")));
        RealtorServiceZipsDTO answer = service.replaceMine(new RealtorServiceZipsRequest(null, List.of(1L, 2L)));
        assertEquals(List.of("32052", "32096"), stored());
        assertEquals(1, answer.skipped().size());
        var skipped = answer.skipped().get(0);
        assertEquals("31631", skipped.zip());
        assertEquals("GA", skipped.stateCode());
        assertEquals(1L, skipped.countyId());
        assertEquals("Hamilton", skipped.countyName());
    }

    @Test
    void moreThan50ZipsAfterExpansionIs400() {
        when(repository.counties(anyCollection())).thenReturn(Map.of(1L, new CountyRow(1, "Big", "FL", "12086")));
        List<CountyZipRow> zips = IntStream.range(0, 51)
                .mapToObj(i -> new CountyZipRow(1, String.valueOf(33000 + i), "FL")).toList();
        when(repository.zipsOfCounties(anyCollection())).thenReturn(zips);
        var error = assertThrows(IllegalArgumentException.class,
                () -> service.replaceMine(new RealtorServiceZipsRequest(null, List.of(1L))));
        assertTrue(error.getMessage().contains("this list has 51 after the counties were expanded"), error.getMessage());
        verify(repository, never()).replace(anyLong(), anyCollection());
    }

    @Test
    void exactly50ZipsAreAccepted() {
        when(repository.counties(anyCollection())).thenReturn(Map.of(1L, new CountyRow(1, "Big", "FL", "12086")));
        when(repository.zipsOfCounties(anyCollection())).thenReturn(IntStream.range(0, 50)
                .mapToObj(i -> new CountyZipRow(1, String.valueOf(33000 + i), "FL")).toList());
        service.replaceMine(new RealtorServiceZipsRequest(null, List.of(1L)));
        assertEquals(50, stored().size());
    }

    @Test
    void anEmptyBodyClearsTheList() {
        service.replaceMine(new RealtorServiceZipsRequest(null, null));
        assertEquals(List.of(), stored());
    }

    @Test
    void getReturnsTheStoredRowsWithTheirActiveFlag() {
        Instant added = Instant.parse("2026-12-01T10:00:00Z");
        when(repository.findForUser(eq(ME), any())).thenReturn(List.of(
                new ServiceZipRow("33101", "FL", List.of("Miami-Dade"), true, added),
                new ServiceZipRow("33130", "FL", List.of("Miami-Dade"), false, added)));
        RealtorServiceZipsDTO answer = service.getMine();
        assertEquals(2, answer.count());
        assertEquals(50, answer.maxZips());
        assertEquals(List.of(true, false), answer.zips().stream().map(z -> z.active()).toList());
        assertEquals(List.of("Miami-Dade"), answer.zips().get(0).counties());
        assertEquals(added, answer.zips().get(0).addedAt());
        assertEquals(List.of(), answer.skipped());
    }

    @SuppressWarnings("unchecked")
    private List<String> stored() {
        ArgumentCaptor<Collection<String>> zips = ArgumentCaptor.forClass(Collection.class);
        verify(repository).replace(eq(ME), zips.capture());
        List<String> list = new ArrayList<>(zips.getValue());
        assertEquals(new ArrayList<>(new TreeSet<>(list)), list, "stored in ZIP order without repeats");
        return list.stream().collect(Collectors.toList());
    }

    // SCRUM-253: suggestions

    private static SuggestionRow candidate(String zip, String state, ServiceZipSuggestionSource source, long id,
                                           String label) {
        return new SuggestionRow(zip, state, List.of("Miami-Dade"), source, id, label);
    }

    @Test
    void suggestionsKeepTheCandidateOrderWithTheirReasons() {
        when(repository.suggestionCandidates(ME)).thenReturn(List.of(
                candidate("33131", "FL", ServiceZipSuggestionSource.DEAL, 42, "Brickell condo sale"),
                candidate("33010", "FL", ServiceZipSuggestionSource.TARGET_COUNTY, 25, "Miami-Dade"),
                candidate("33139", "FL", ServiceZipSuggestionSource.LEAD, 9, "Miami Beach buyer")));
        ServiceZipSuggestionsDTO answer = service.suggestMine();
        assertEquals(List.of("33131", "33010", "33139"), suggested(answer));
        assertEquals(List.of("Deal: Brickell condo sale", "Target county: Miami-Dade", "Lead: Miami Beach buyer"),
                answer.suggestions().stream().map(ServiceZipSuggestionDTO::reason).toList());
        ServiceZipSuggestionDTO deal = answer.suggestions().get(0);
        assertEquals(ServiceZipSuggestionSource.DEAL, deal.source());
        assertEquals(42L, deal.sourceId());
        assertEquals("FL", deal.stateCode());
        assertEquals(List.of("Miami-Dade"), deal.counties());
        assertEquals(3, answer.count());
        assertEquals(50, answer.limit());
    }

    @Test
    void aZipFoundTwiceIsSuggestedOnceWithItsFirstSource() {
        when(repository.suggestionCandidates(ME)).thenReturn(List.of(
                candidate("33131", "FL", ServiceZipSuggestionSource.DEAL, 42, "Brickell condo sale"),
                candidate("33131", "FL", ServiceZipSuggestionSource.TARGET_COUNTY, 25, "Miami-Dade"),
                candidate("33131", "FL", ServiceZipSuggestionSource.LEAD, 9, "Buyer")));
        ServiceZipSuggestionsDTO answer = service.suggestMine();
        assertEquals(1, answer.count());
        assertEquals(ServiceZipSuggestionSource.DEAL, answer.suggestions().get(0).source());
    }

    @Test
    void zipsOfStatesWithoutAValidLicenseAndStoredZipsAreLeftOut() {
        when(repository.storedZips(ME)).thenReturn(Set.of("33130"));
        when(repository.suggestionCandidates(ME)).thenReturn(List.of(
                candidate("30303", "GA", ServiceZipSuggestionSource.DEAL, 1, "Atlanta sale"),
                candidate("33130", "FL", ServiceZipSuggestionSource.DEAL, 2, "Already chosen"),
                candidate("33131", "FL", ServiceZipSuggestionSource.TARGET_COUNTY, 25, "Miami-Dade")));
        assertEquals(List.of("33131"), suggested(service.suggestMine()));
    }

    @Test
    void atMost50SuggestionsAreGiven() {
        when(repository.suggestionCandidates(ME)).thenReturn(IntStream.range(0, 80)
                .mapToObj(n -> candidate(String.valueOf(33000 + n), "FL", ServiceZipSuggestionSource.TARGET_COUNTY,
                        25, "Miami-Dade")).toList());
        ServiceZipSuggestionsDTO answer = service.suggestMine();
        assertEquals(50, answer.count());
        assertEquals("33000", answer.suggestions().get(0).zip());
        assertEquals("33049", answer.suggestions().get(49).zip());
    }

    @Test
    void withoutAValidLicenseTheListIsEmptyAndNothingElseIsRead() {
        when(repository.licensedStates(eq(ME), any())).thenReturn(Set.of());
        ServiceZipSuggestionsDTO answer = service.suggestMine();
        assertEquals(List.of(), answer.suggestions());
        assertEquals(0, answer.count());
        verify(repository, never()).suggestionCandidates(anyLong());
        verify(repository, never()).storedZips(anyLong());
    }

    @Test
    void aRealtorWithoutDataGetsAnEmptyList() {
        when(repository.suggestionCandidates(ME)).thenReturn(List.of());
        ServiceZipSuggestionsDTO answer = service.suggestMine();
        assertEquals(List.of(), answer.suggestions());
        assertEquals(50, answer.limit());
        verify(repository, never()).replace(anyLong(), anyCollection());
    }

    private static List<String> suggested(ServiceZipSuggestionsDTO answer) {
        return answer.suggestions().stream().map(ServiceZipSuggestionDTO::zip).toList();
    }
}
