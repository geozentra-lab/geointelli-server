package com.geointelli.ai.property.service.dto;

import java.time.Instant;
import com.fasterxml.jackson.annotation.JsonFormat;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Rule-owner visibility into actual evaluation and delivery progress.
 *
 * <p>SCRUM-245 added {@code totalMatches}, {@code firstRun} and {@code note}: progress is
 * {@code scannedMatches} of {@code totalMatches}, and the first check of a search only records its current
 * properties, without notifying.
 */
public record AlertMonitoringStatusDTO(Long alertRuleId, boolean monitoringEnabled, boolean publisherEnabled,
    boolean effectivePaused, String status, boolean baselineEstablished, long generation,
    @Schema(description = "Properties read so far by the current or last check.", example = "41500")
    long scannedMatches,
    @Schema(description = "Properties the search matched when the current or last check started, so progress is "
        + "scannedMatches of totalMatches. Counted once at the start, so scannedMatches can end slightly above or "
        + "below it if properties change during the check. Null before the first check starts, after the search or "
        + "the alert is edited until the next check counts it again, and when the search is blocked as too broad "
        + "(lastErrorCode SEARCH_TOO_BROAD).", example = "80000", nullable = true)
    Long totalMatches,
    @JsonFormat(shape = JsonFormat.Shape.STRING) Instant lastEvaluatedAt,
    @JsonFormat(shape = JsonFormat.Shape.STRING) Instant nextEvaluationAt,
    @Schema(description = "Why the last check stopped, for example SEARCH_TOO_BROAD when the search matches more "
        + "properties than the alert limit.", example = "SEARCH_TOO_BROAD", nullable = true)
    String lastErrorCode,
    long pendingEvents, long sentEvents, long failedEvents,
    @Schema(description = "True while the alert has no starting list for its current search: that check only "
        + "records the properties it finds and never notifies. Notifications start with the next check.")
    boolean firstRun,
    @Schema(description = "Short sentence for the user explaining a first check or a search refused as too broad; "
        + "null otherwise.",
        example = "First check: saving the properties that match today. You will be notified of changes from the "
            + "next check.", nullable = true)
    String note) {

    /** Note shown during a first check, which records the current properties and never notifies. */
    public static final String FIRST_RUN_NOTE = "First check: saving the properties that match today. "
            + "You will be notified of changes from the next check.";
}
