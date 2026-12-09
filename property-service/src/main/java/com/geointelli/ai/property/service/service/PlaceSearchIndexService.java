package com.geointelli.ai.property.service.service;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.geointelli.ai.property.service.enums.IngestionDataset;
import com.geointelli.ai.property.service.enums.PlaceType;

/**
 * Keeps the place-name index of the unified map search (SCRUM-219, migration V64) in step with the states, counties
 * and boundary tables it is built from. A rebuild replaces every row in one transaction, so searches keep the previous
 * rows until it commits. It runs one minute after the application starts, then once a day (both
 * {@code search.places.refresh.*}), and after each import of a {@link #SOURCE_DATASETS} file.
 */
public interface PlaceSearchIndexService {

    /** Reference imports whose tables the index is built from: a successful one rebuilds the index. */
    Set<IngestionDataset> SOURCE_DATASETS = EnumSet.of(IngestionDataset.PLACES, IngestionDataset.ZCTA,
            IngestionDataset.NEIGHBORHOODS);

    /**
     * What a rebuild did.
     *
     * @param rebuilt        false when the index table does not exist (migration V64 not applied)
     * @param rows           rows written per place type; a type whose boundary table does not exist is missing
     * @param durationMillis time the rebuild took
     */
    record RefreshResult(boolean rebuilt, Map<PlaceType, Integer> rows, long durationMillis) {}

    /**
     * Rebuilds the index now.
     *
     * @return what was written; not rebuilt when the index table does not exist
     */
    RefreshResult refresh();

    /**
     * Rebuilds the index, logging a failure instead of throwing it: used after an import and on schedule, where a
     * failed rebuild must not fail anything else (the previous rows stay).
     *
     * @param reason why it runs, for the log
     */
    void refreshQuietly(String reason);
}
