package com.geointelli.ai.property.service.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** SCRUM-252: the shared list of U.S. state, district and territory codes. */
class UsStatesTest {

    @Test
    void holdsTheFiftyStatesDcAndFiveTerritories() {
        assertEquals(56, UsStates.count());
    }

    @ParameterizedTest
    @ValueSource(strings = { "FL", "NY", "TX", "ct", " ny ", "DC", "PR", "VI", "GU", "AS", "MP" })
    void acceptsEveryListedCodeInAnyCase(String code) {
        assertTrue(UsStates.isCode(code));
    }

    @ParameterizedTest
    @ValueSource(strings = { "ZZ", "XX", "F", "FLA", "Florida", "", " " })
    void refusesUnknownCodesAndNames(String code) {
        assertFalse(UsStates.isCode(code));
    }

    @Test
    void nullIsNotACode() {
        assertFalse(UsStates.isCode(null));
        assertTrue(UsStates.byCodeOrName(null).isEmpty());
    }

    @Test
    void findsAnEntryByCodeOrName() {
        assertEquals("New York", UsStates.byCode("ny").orElseThrow().name());
        assertEquals("FL", UsStates.byCodeOrName("florida").orElseThrow().code());
        assertEquals("DC", UsStates.byCodeOrName("District of Columbia").orElseThrow().code());
        assertTrue(UsStates.byCodeOrName("Atlantis").isEmpty());
    }
}
