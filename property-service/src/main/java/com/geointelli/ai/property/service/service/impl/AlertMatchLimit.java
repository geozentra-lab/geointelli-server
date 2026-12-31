package com.geointelli.ai.property.service.service.impl;

import java.util.Locale;
import java.util.OptionalLong;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.service.PropertySearchService;

/**
 * The limit on how many properties an alert's saved search may match (SCRUM-245, {@code alerts.max-matches}).
 * Shared by alert creation, which refuses a broader search, and by the background checks, which block it.
 */
final class AlertMatchLimit {
    /** {@code lastErrorCode} of an alert whose search matches more properties than the limit. */
    static final String SEARCH_TOO_BROAD = "SEARCH_TOO_BROAD";

    private AlertMatchLimit() {
    }

    /**
     * How many properties the filters match, or empty when more than {@code limit} match. Reads at most
     * {@code limit + 1} IDs, so a search of the whole state costs no more than one at the limit.
     */
    static OptionalLong count(PropertySearchService search, PropertySearchRequest filters, int limit) {
        int matches = search.countMatchesUpTo(filters, limit + 1);
        return matches > limit ? OptionalLong.empty() : OptionalLong.of(matches);
    }

    /** What a user whose search goes over the limit is told, for example "more than 10,000 properties". */
    static String tooBroadMessage(int limit) {
        return String.format(Locale.US, "This search matches more than %,d properties, too many to monitor. "
                + "Narrow it down (city, ZIP code, price, property type) so it can be monitored.", limit);
    }
}
