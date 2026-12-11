package com.geointelli.ai.property.service.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * Import job types known to the admin import-job tracking (SCRUM-187, SCRUM-188). Tracked types persist a job
 * with an ID, a status, counters and errors; the remaining ones are legacy loaders that run without a job record.
 */
@Getter
@AllArgsConstructor
public enum ImportJobType {
    /** Mapillary image backfill ({@code image_backfill_jobs}); numeric job IDs. */
    MAPILLARY_IMAGE_BACKFILL(true, "Background Mapillary image backfill persisted in image_backfill_jobs"),
    /** CSV file and folder imports ({@code /api/ingestion/import/*}); UUID job IDs in {@code ingestion_jobs}. */
    CSV_IMPORT(true, "Background CSV import persisted in ingestion_jobs"),
    /** Miami-Dade API ingestion ({@code /api/ingestion/run}, {@code /api/ingestion/ingest_*}); UUID job IDs. */
    PROPERTY_INGESTION(true, "Background Miami-Dade property ingestion persisted in ingestion_jobs"),
    /** Environmental reference data ({@code /api/ingestion/import/flood-zones} ...), loaded with PostgreSQL COPY. */
    REFERENCE_DATA_IMPORT(true, "Background environmental reference data import (PostgreSQL COPY) persisted in ingestion_jobs"),
    /**
     * School assignment and school score v2 of one county or of every county with attendance zones
     * ({@code /api/property-school-analysis/assign}, {@code calculate-all?version=2}, SCRUM-203); no input file.
     */
    SCHOOL_SCORING(true, "Background school assignment and school score v2 (SCRUM-203) persisted in ingestion_jobs"),
    /**
     * Monthly sale prices by ZIP and county computed from our recorded sales
     * ({@code /api/admin/market-evidence/recorded-sales/refresh} and its daily schedule, SCRUM-220); no input file.
     */
    RECORDED_SALE_STATISTICS(true, "Background monthly sale prices from recorded sales (SCRUM-220) persisted in ingestion_jobs"),
    /** Legacy address-matched image loader ({@code /api/images/import/*}); runs without a job record. */
    PROPERTY_IMAGE_CSV_IMPORT(false, "Legacy image CSV loader started without a job ID; no job record is persisted");

    /** Whether this type persists a job that can be listed and inspected. */
    private final boolean tracked;

    /** Short explanation shown to administrators. */
    private final String description;
}
