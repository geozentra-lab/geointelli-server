package com.geointelli.ai.property.service.exception;

/**
 * A CSV row that is left out of an import job while the rest of the file goes on (SCRUM-226): the job records the row
 * as FAILED with {@link #getReason()} and ends PARTIAL. The importer throws it before writing anything for the row.
 * <p>
 * An {@link IllegalArgumentException}, so that an import without a job (one transaction for the whole file) still
 * stops at the row as for any invalid row.
 */
public class ImportRowRejectedException extends IllegalArgumentException {

    private final String reason;

    /**
     * @param reason error code of the job item, such as {@code TOWN_REQUIRED}
     * @param message what is wrong with the row, for the job item
     */
    public ImportRowRejectedException(String reason, String message) {
        super(message);
        this.reason = reason;
    }

    public String getReason() {
        return reason;
    }
}
