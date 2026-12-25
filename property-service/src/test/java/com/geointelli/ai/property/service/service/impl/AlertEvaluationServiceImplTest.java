package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.config.AlertMonitoringProperties;
import com.geointelli.ai.property.service.dto.AlertSearchDefinitionDTO;
import com.geointelli.ai.property.service.dto.SavedSearchFilters;
import com.geointelli.ai.property.service.dto.NewMatchPayloadDTO;
import com.geointelli.ai.property.service.entity.*;
import com.geointelli.ai.property.service.exception.AlertEvaluationException;
import com.geointelli.ai.property.service.repository.*;
import com.geointelli.ai.property.service.service.AlertSearchDefinitionService;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.ValuationAlertEvaluationService;

class AlertEvaluationServiceImplTest {
    final AlertRuleRepository rules = mock(AlertRuleRepository.class);
    final AlertEvaluationStateRepository states = mock(AlertEvaluationStateRepository.class);
    final AlertMonitoringRepository monitoring = mock(AlertMonitoringRepository.class);
    final AlertOutboxRepository outbox = mock(AlertOutboxRepository.class);
    final AlertSearchDefinitionService definitions = mock(AlertSearchDefinitionService.class);
    final PropertySearchService search = mock(PropertySearchService.class);
    final AlertMonitoringProperties settings = new AlertMonitoringProperties();
    final Instant now = Instant.parse("2026-10-25T10:00:00Z");
    final SavedSearchFilters filters = new SavedSearchFilters();
    final AlertRule rule = new AlertRule();
    final AlertEvaluationState state = new AlertEvaluationState();
    final AlertEvaluationServiceImpl service = new AlertEvaluationServiceImpl(rules, states, monitoring, outbox,
            definitions, search, settings, new ObjectMapper().findAndRegisterModules(),
            Clock.fixed(now, ZoneOffset.UTC), mock(ValuationAlertEvaluationService.class));

    @BeforeEach
    void setup() {
        settings.setEnabled(true);
        settings.setIdBatchSize(2);
        User user = new User();
        user.setId(9L);
        SavedSearch saved = new SavedSearch();
        saved.setId(4L);
        saved.setUser(user);
        rule.setId(1L);
        rule.setUser(user);
        rule.setSavedSearch(saved);
        rule.setName("Miami");
        rule.setEventType(AlertEventType.NEW_MATCH);
        state.setRuleId(1L);
        when(monitoring.lockNextDueRule(now)).thenReturn(1L);
        when(rules.findById(1L)).thenReturn(Optional.of(rule));
        when(states.findById(1L)).thenReturn(Optional.of(state));
        when(definitions.resolve(rule)).thenReturn(new AlertSearchDefinitionDTO(filters, "hash", "stamp"));
        when(search.findMatchingIds(eq(filters), anyLong(), eq(2))).thenReturn(List.of());
    }

    @Test
    void firstScanIsSilentEvenWithMatches() {
        when(search.findMatchingIds(filters, 0, 2)).thenReturn(List.of(10L));
        assertTrue(service.processNextBatch());
        assertEquals("BASELINED", state.getStatus());
        assertEquals(1, state.getMatchedCount());
        assertEquals(now.plusSeconds(86400), state.getNextEvaluationAt());
        verifyNoInteractions(outbox);
    }

    @Test
    void fullBatchResumesAtLastIdWithoutPublishingEarly() {
        when(search.findMatchingIds(filters, 0, 2)).thenReturn(List.of(10L, 20L));
        when(search.findMatchingIds(filters, 20, 2)).thenReturn(List.of(30L));
        service.processNextBatch();
        assertTrue(state.isRunning());
        assertEquals(20, state.getCursorId());
        verifyNoInteractions(outbox);
        service.processNextBatch();
        assertEquals("BASELINED", state.getStatus());
        assertEquals(3, state.getMatchedCount());
        verify(monitoring).addMatches(1, 1, List.of(30L));
    }

    @Test
    void nextScanEmitsOneAggregatedEvent() {
        state.setBaselineGeneration(1L);
        state.setGeneration(1);
        state.setBaselineHash("hash");
        when(monitoring.countNew(1, 2, 1)).thenReturn(150L);
        when(monitoring.previewNew(1, 2, 1)).thenReturn(List.of(90L));
        when(monitoring.recipient(9)).thenReturn("keycloak-user");
        service.processNextBatch();
        ArgumentCaptor<AlertOutboxEvent> event = ArgumentCaptor.forClass(AlertOutboxEvent.class);
        verify(outbox).save(event.capture());
        assertEquals(150, event.getValue().getPayload().get("newMatchCount").asInt());
        assertTrue(event.getValue().getPayload().get("previewTruncated").asBoolean());
        assertEquals("keycloak-user", event.getValue().getRecipientKeycloakId());
        assertEquals("COMPLETED", state.getStatus());
    }

    @Test
    void changedFiltersEstablishNewSilentBaseline() {
        state.setBaselineGeneration(1L);
        state.setGeneration(1);
        state.setBaselineHash("old");
        service.processNextBatch();
        assertEquals("BASELINED", state.getStatus());
        verifyNoInteractions(outbox);
    }

    @Test
    void completionAndStartUseMicrosecondsEvenWithinTheSameClockTick() throws Exception {
        Instant precise = Instant.parse("2026-10-30T01:38:04.720653200Z");
        Instant expected = precise.truncatedTo(ChronoUnit.MICROS);
        when(monitoring.lockNextDueRule(expected)).thenReturn(1L);
        state.setBaselineGeneration(1L);
        state.setGeneration(1);
        state.setBaselineHash("hash");
        when(search.findMatchingIds(filters, 0, 2)).thenReturn(List.of(90L));
        when(monitoring.countNew(1, 2, 1)).thenReturn(1L);
        when(monitoring.previewNew(1, 2, 1)).thenReturn(List.of(90L));
        when(monitoring.recipient(9)).thenReturn("keycloak-user");
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        AlertEvaluationServiceImpl preciseService = new AlertEvaluationServiceImpl(rules, states, monitoring, outbox,
                definitions, search, settings, mapper, Clock.fixed(precise, ZoneOffset.UTC),
                mock(ValuationAlertEvaluationService.class));
        preciseService.processNextBatch();
        ArgumentCaptor<AlertOutboxEvent> captured = ArgumentCaptor.forClass(AlertOutboxEvent.class);
        verify(outbox).save(captured.capture());
        AlertOutboxEvent event = captured.getValue();
        var payload = mapper.treeToValue(event.getPayload(), NewMatchPayloadDTO.class);
        assertEquals(expected, event.getOccurredAt());
        assertEquals(expected, payload.observationFinishedAt());
        assertEquals(expected, payload.observationStartedAt());
        assertFalse(payload.observationStartedAt().isAfter(payload.observationFinishedAt()));
        assertFalse(payload.observationFinishedAt().isAfter(event.getOccurredAt()));
    }

    @Test
    void unchangedMembershipEmitsNothing() {
        state.setBaselineGeneration(1L);
        state.setGeneration(1);
        state.setBaselineHash("hash");
        service.processNextBatch();
        assertEquals("COMPLETED", state.getStatus());
        verifyNoInteractions(outbox);
    }

    @Test
    void unsupportedSourceIsBlocked() {
        rule.setEventType(AlertEventType.LISTING_PRICE_CHANGED);
        service.processNextBatch();
        assertEquals("UNSUPPORTED_SOURCE", state.getLastErrorCode());
        verifyNoInteractions(search, outbox);
    }

    @Test
    void invalidStoredFiltersAreBlocked() {
        when(definitions.resolve(rule)).thenThrow(new IllegalArgumentException());
        service.processNextBatch();
        assertEquals("BLOCKED", state.getStatus());
        verifyNoInteractions(search);
    }

    @Test
    void invalidCursorFailsInsteadOfLosingMatches() {
        when(search.findMatchingIds(filters, 0, 2)).thenReturn(List.of(20L, 10L));
        assertThrows(AlertEvaluationException.class, service::processNextBatch);
        verifyNoInteractions(outbox);
    }

    @Test
    void matchesAreCountedOnceWhenACheckStartsSoProgressHasATotal() {
        // SCRUM-245: the total is counted before the first batch and kept for the whole check
        when(search.countMatchesUpTo(filters, 10_001)).thenReturn(3);
        when(search.findMatchingIds(filters, 0, 2)).thenReturn(List.of(10L, 20L));
        when(search.findMatchingIds(filters, 20, 2)).thenReturn(List.of(30L));
        service.processNextBatch();
        assertEquals("SCANNING", state.getStatus());
        assertEquals(2, state.getMatchedCount());
        assertEquals(3L, state.getTotalMatches());
        service.processNextBatch();
        assertEquals("BASELINED", state.getStatus());
        assertEquals(3, state.getMatchedCount());
        assertEquals(3L, state.getTotalMatches());
        verify(search, times(1)).countMatchesUpTo(any(), anyInt());
    }

    @Test
    void aSearchOverTheLimitIsBlockedWithoutBeingScanned() {
        settings.setMaxMatches(5);
        state.setTotalMatches(4L);
        when(search.countMatchesUpTo(filters, 6)).thenReturn(6);
        assertTrue(service.processNextBatch());
        assertEquals("BLOCKED", state.getStatus());
        assertEquals("SEARCH_TOO_BROAD", state.getLastErrorCode());
        assertNull(state.getTotalMatches());
        assertFalse(state.isRunning());
        assertEquals(0, state.getGeneration());
        // checked again at the alert's cadence (daily here), not every few minutes
        assertEquals(now.plusSeconds(86400), state.getNextEvaluationAt());
        verify(search, never()).findMatchingIds(any(), anyLong(), anyInt());
        verify(monitoring, never()).addMatches(anyLong(), anyLong(), any());
        verify(states, atLeastOnce()).save(state);
        verifyNoInteractions(outbox);
    }

    @Test
    void aWeeklyAlertOverTheLimitIsCheckedAgainAWeekLater() {
        rule.setCadence(AlertCadence.WEEKLY);
        when(search.countMatchesUpTo(filters, 10_001)).thenReturn(10_001);
        service.processNextBatch();
        assertEquals("SEARCH_TOO_BROAD", state.getLastErrorCode());
        assertEquals(now.plusSeconds(7 * 86400), state.getNextEvaluationAt());
    }

    @Test
    void aSearchAtExactlyTheLimitIsScanned() {
        when(search.countMatchesUpTo(filters, 10_001)).thenReturn(10_000);
        service.processNextBatch();
        assertEquals("BASELINED", state.getStatus());
        assertEquals(10_000L, state.getTotalMatches());
        assertNull(state.getLastErrorCode());
    }

    @Test
    void aSearchChangedDuringACheckIsCountedAgainWhenTheCheckRestarts() {
        when(search.countMatchesUpTo(filters, 10_001)).thenReturn(3);
        when(search.findMatchingIds(filters, 0, 2)).thenReturn(List.of(10L, 20L));
        service.processNextBatch();
        assertTrue(state.isRunning());
        assertEquals(3L, state.getTotalMatches());
        assertEquals(2, state.getMatchedCount());
        assertEquals(1, state.getGeneration());

        // the user narrows the search while the check is still running
        SavedSearchFilters narrower = new SavedSearchFilters();
        narrower.setCity("Miami Beach");
        when(definitions.resolve(rule)).thenReturn(new AlertSearchDefinitionDTO(narrower, "narrower", "edited"));
        when(search.countMatchesUpTo(narrower, 10_001)).thenReturn(1);
        when(search.findMatchingIds(narrower, 0, 2)).thenReturn(List.of(40L));
        service.processNextBatch();

        verify(search).countMatchesUpTo(narrower, 10_001);
        verify(search, times(2)).countMatchesUpTo(any(), anyInt());
        assertEquals(1L, state.getTotalMatches());
        assertEquals(1, state.getMatchedCount());
        assertEquals(2, state.getGeneration());
        assertEquals("narrower", state.getRunHash());
        assertEquals("BASELINED", state.getStatus());
        verify(search, never()).findMatchingIds(narrower, 20, 2);
        verify(monitoring).addMatches(1, 2, List.of(40L));
    }

    @Test
    void aSearchWidenedOverTheLimitDuringACheckIsBlockedAtTheRestart() {
        when(search.countMatchesUpTo(filters, 10_001)).thenReturn(3);
        when(search.findMatchingIds(filters, 0, 2)).thenReturn(List.of(10L, 20L));
        service.processNextBatch();
        assertEquals(3L, state.getTotalMatches());

        SavedSearchFilters wider = new SavedSearchFilters();
        wider.setState("FL");
        when(definitions.resolve(rule)).thenReturn(new AlertSearchDefinitionDTO(wider, "wider", "edited"));
        when(search.countMatchesUpTo(wider, 10_001)).thenReturn(10_001);
        service.processNextBatch();

        assertEquals("BLOCKED", state.getStatus());
        assertEquals("SEARCH_TOO_BROAD", state.getLastErrorCode());
        assertNull(state.getTotalMatches());
        assertFalse(state.isRunning());
        verify(search, never()).findMatchingIds(eq(wider), anyLong(), anyInt());
        // once when the first check started, once when the widened search was blocked: no partial list is kept
        verify(monitoring, times(2)).clearStaging(1L, null);
    }

    @Test
    void disabledMonitoringDoesNotTouchDatabase() {
        settings.setEnabled(false);
        assertFalse(service.processNextBatch());
        service.prepare();
        verifyNoInteractions(monitoring, rules, states);
    }

    @Test
    void noDueRuleReturnsImmediately() {
        when(monitoring.lockNextDueRule(now)).thenReturn(null);
        assertFalse(service.processNextBatch());
        verifyNoInteractions(rules, states);
    }

    @Test
    void failureKeepsCursorForRetry() {
        state.setRunning(true);
        state.setCursorId(20);
        when(rules.findOwnedForUpdate(1L, 9L)).thenReturn(Optional.of(rule));
        service.recordFailure(1L);
        assertTrue(state.isRunning());
        assertEquals(20, state.getCursorId());
        assertEquals(now.plusSeconds(300), state.getNextEvaluationAt());
    }
}
