package com.geointelli.ai.property.service.exception;

import com.geointelli.ai.property.service.entity.ListingRejectionReason;
import lombok.Getter;

/**
 * One listing record cannot be stored (SCRUM-119). Thrown by the normalization and caught by the import, which counts
 * the record as rejected and goes on; it never reaches the client as an error.
 */
@Getter
public class InvalidListingRecordException extends RuntimeException {
    private final ListingRejectionReason reason;

    public InvalidListingRecordException(ListingRejectionReason reason, String detail) {
        super(detail);
        this.reason = reason;
    }
}
