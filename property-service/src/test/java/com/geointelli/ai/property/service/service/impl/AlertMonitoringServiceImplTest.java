package com.geointelli.ai.property.service.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import com.geointelli.ai.property.service.config.AlertMonitoringProperties;
import com.geointelli.ai.property.service.dto.AlertMonitoringStatusDTO;
import com.geointelli.ai.property.service.entity.*;
import com.geointelli.ai.property.service.repository.*;
import com.geointelli.ai.property.service.service.AlertEvaluationScheduleService;
import com.geointelli.ai.property.service.service.CurrentUserService;

class AlertMonitoringServiceImplTest {
    final AlertRuleRepository rules = mock(AlertRuleRepository.class);
    final AlertEvaluationStateRepository states = mock(AlertEvaluationStateRepository.class);
    final AlertOutboxRepository outbox = mock(AlertOutboxRepository.class);
    final CurrentUserService current = mock(CurrentUserService.class);
    final AlertEvaluationScheduleService schedule = mock(AlertEvaluationScheduleService.class);
    final AlertMonitoringProperties settings = new AlertMonitoringProperties();
    final AlertMonitoringServiceImpl service = new AlertMonitoringServiceImpl(rules, states, outbox, current, schedule,
            settings);
    final AlertRule rule = new AlertRule();

    @BeforeEach
    void setup() {
        User user = new User();
        user.setId(8L);
        when(current.getCurrentUserEntity()).thenReturn(user);
        rule.setId(1L);
        rule.setEventType(AlertEventType.NEW_MATCH);
        when(rules.findByIdAndUser_Id(1L, 8L)).thenReturn(Optional.of(rule));
        when(rules.findOwnedForUpdate(1L, 8L)).thenReturn(Optional.of(rule));
    }

    @Test
    void disabledStatusDoesNotQueryNewTables() {
        assertEquals("DISABLED", service.status(1L).status());
        verifyNoInteractions(states, outbox);
    }

    @Test
    void aFirstCheckReportsItsProgressAndThatItWillNotNotify() {
        // SCRUM-245: the QA case, 41,500 of 80,000 read, no starting list yet
        settings.setEnabled(true);
        AlertEvaluationState state = scanning(41_500, 80_000L);
        when(states.findById(1L)).thenReturn(Optional.of(state));
        AlertMonitoringStatusDTO status = service.status(1L);
        assertEquals("SCANNING", status.status());
        assertEquals(41_500, status.scannedMatches());
        assertEquals(80_000L, status.totalMatches());
        assertFalse(status.baselineEstablished());
        assertTrue(status.firstRun());
        assertEquals("First check: saving the properties that match today. "
                + "You will be notified of changes from the next check.", status.note());
    }

    @Test
    void aLaterCheckOfTheSameSearchIsNotAFirstRun() {
        settings.setEnabled(true);
        AlertEvaluationState state = scanning(10, 30L);
        state.setBaselineGeneration(1L);
        state.setBaselineHash("hash");
        when(states.findById(1L)).thenReturn(Optional.of(state));
        AlertMonitoringStatusDTO status = service.status(1L);
        assertTrue(status.baselineEstablished());
        assertFalse(status.firstRun());
        assertNull(status.note());
        assertEquals(30L, status.totalMatches());
    }

    @Test
    void aCheckOfAChangedSearchStartsANewSilentList() {
        settings.setEnabled(true);
        AlertEvaluationState state = scanning(10, 30L);
        state.setBaselineGeneration(1L);
        state.setBaselineHash("old filters");
        when(states.findById(1L)).thenReturn(Optional.of(state));
        AlertMonitoringStatusDTO status = service.status(1L);
        assertTrue(status.firstRun());
        assertEquals(AlertMonitoringStatusDTO.FIRST_RUN_NOTE, status.note());
    }

    @Test
    void aSearchBlockedAsTooBroadExplainsWhy() {
        settings.setEnabled(true);
        AlertEvaluationState state = new AlertEvaluationState();
        state.setStatus("BLOCKED");
        state.setLastErrorCode("SEARCH_TOO_BROAD");
        when(states.findById(1L)).thenReturn(Optional.of(state));
        AlertMonitoringStatusDTO status = service.status(1L);
        assertEquals("SEARCH_TOO_BROAD", status.lastErrorCode());
        assertNull(status.totalMatches());
        assertTrue(status.note().startsWith("This search matches more than 10,000 properties"), status.note());
    }

    @Test
    void otherBlockedAndPausedAlertsGetNoNote() {
        settings.setEnabled(true);
        AlertEvaluationState state = new AlertEvaluationState();
        state.setStatus("BLOCKED");
        state.setLastErrorCode("UNSUPPORTED_SOURCE");
        when(states.findById(1L)).thenReturn(Optional.of(state));
        assertNull(service.status(1L).note());
        rule.setPaused(true);
        state.setStatus("READY");
        AlertMonitoringStatusDTO paused = service.status(1L);
        assertTrue(paused.firstRun());
        assertNull(paused.note());
    }

    @Test
    void disabledMonitoringReportsNoFirstRunOrTotal() {
        AlertMonitoringStatusDTO status = service.status(1L);
        assertFalse(status.firstRun());
        assertNull(status.totalMatches());
        assertNull(status.note());
    }

    private static AlertEvaluationState scanning(long scanned, Long total) {
        AlertEvaluationState state = new AlertEvaluationState();
        state.setStatus("SCANNING");
        state.setRunning(true);
        state.setGeneration(2);
        state.setRunHash("hash");
        state.setMatchedCount(scanned);
        state.setTotalMatches(total);
        return state;
    }

    @Test
    void missingOwnedRuleIs404() {
        assertEquals(404,
                assertThrows(ResponseStatusException.class, () -> service.status(2L)).getStatusCode().value());
    }

    @Test
    void manualScanIsQueuedWhenEnabled() {
        settings.setEnabled(true);
        service.evaluate(1L);
        verify(schedule).rescheduleRule(1L);
    }

    @Test
    void pausedSavedSearchPreventsManualScan() {
        settings.setEnabled(true);
        SavedSearch saved = new SavedSearch();
        saved.setPaused(true);
        rule.setSavedSearch(saved);
        assertEquals(409,
                assertThrows(ResponseStatusException.class, () -> service.evaluate(1L)).getStatusCode().value());
        verifyNoInteractions(schedule);
    }

    @Test
    void disabledEvaluationIs409() {
        assertEquals(409,
                assertThrows(ResponseStatusException.class, () -> service.evaluate(1L)).getStatusCode().value());
    }

    @Test
    void valuationRuleCanBeScheduledWhileListingRulesRemainUnsupported() {
        settings.setEnabled(true);
        rule.setEventType(AlertEventType.VALUATION_CHANGED);
        service.evaluate(1L);
        verify(schedule).rescheduleRule(1L);
        rule.setEventType(AlertEventType.LISTING_PRICE_CHANGED);
        assertEquals(409,
                assertThrows(ResponseStatusException.class, () -> service.evaluate(1L)).getStatusCode().value());
    }
}
