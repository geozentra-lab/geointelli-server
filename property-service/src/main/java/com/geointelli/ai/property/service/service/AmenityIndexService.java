package com.geointelli.ai.property.service.service;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import com.geointelli.ai.property.service.enums.Amenity;

/**
 * The amenity index the property search filters by (migration V78): which properties have each amenity, and which
 * counties publish it. A county publishes an amenity when at least {@code search.amenities.min-county-share} (1 % by
 * default) of its properties with described extra features show it; a property without the amenity is only known to
 * have none in such a county.
 *
 * <p>A rebuild replaces both tables in one transaction and takes minutes. It runs two minutes after the application
 * starts while the index is empty ({@code search.amenities.refresh.*}), and when an admin asks for it
 * ({@link #startRefresh}). One rebuild at a time on a server; a failed one keeps the previous rows.
 */
public interface AmenityIndexService {

    /**
     * What a rebuild did.
     *
     * @param rebuilt        false when the tables of V78 do not exist, or another rebuild was running
     * @param properties     properties written per amenity; empty when not rebuilt
     * @param durationMillis time the rebuild took
     */
    record RefreshResult(boolean rebuilt, Map<Amenity, Integer> properties, long durationMillis) {}

    /** Answer to a request to start a rebuild. */
    enum StartResult {
        /** The rebuild runs in the background. */
        STARTED,
        /** A rebuild is already running on this server. */
        ALREADY_RUNNING,
        /** The tables of V78 do not exist. */
        TABLES_MISSING
    }

    /** How the last rebuild on this server ended. */
    enum Outcome {
        /** Both tables were filled again. */
        SUCCESS,
        /** Nothing written: another server held the rebuild lock, or the tables of V78 do not exist. */
        SKIPPED,
        /** The rebuild failed; the previous rows stay. */
        FAILED
    }

    /**
     * Rebuilds on this server since it started.
     *
     * @param running        a rebuild is running now
     * @param lastStartedAt  start of the last rebuild; null when none ran
     * @param lastFinishedAt end of the last finished rebuild; null when none finished
     * @param lastOutcome    how it ended; null when none finished
     * @param properties     properties written per amenity by the last successful rebuild; empty when none
     * @param lastError      why the last rebuild failed; null unless it failed
     */
    record Status(boolean running, Instant lastStartedAt, Instant lastFinishedAt, Outcome lastOutcome,
                  Map<Amenity, Integer> properties, String lastError) {}

    /**
     * Starts a rebuild in the background and returns at once.
     *
     * @return STARTED, or why not
     */
    StartResult startRefresh();

    /**
     * Rebuilds the index now, in the calling thread.
     *
     * @return what was written; not rebuilt when a rebuild is already running on this server
     */
    RefreshResult refresh();

    /**
     * Rebuilds the index now, logging a failure instead of throwing it: at startup, a failed rebuild must fail
     * nothing else (the previous rows stay).
     *
     * @param reason why it runs, for the log
     */
    void refreshQuietly(String reason);

    /** The rebuilds on this server. */
    Status status();

    /** Whether the index can answer: the tables of V78 exist and a rebuild has filled them. */
    boolean isBuilt();

    /**
     * Counties where at least one property shows the amenity: a county outside them has no property with it.
     *
     * @param amenity the amenity
     * @return empty when the index is not built ({@link #isBuilt})
     */
    Set<Long> countiesShowing(Amenity amenity);

    /**
     * Counties publishing the amenity (the share above): only there does a property without it count as having none.
     *
     * @param amenity the amenity
     * @return empty when the index is not built ({@link #isBuilt})
     */
    Set<Long> countiesPublishing(Amenity amenity);
}
