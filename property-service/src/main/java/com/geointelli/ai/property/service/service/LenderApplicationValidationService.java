package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.entity.LenderApplication;

/** Shared normalization and consistency checks for manual updates and imported snapshots. */
public interface LenderApplicationValidationService {
    void validate(LenderApplication application);

    /**
     * Checks the Bean Validation constraints of a request such as an import row; throws one
     * {@link IllegalArgumentException} naming every broken field and its rule, e.g. {@code requestedAmount: ...}.
     */
    void validateRequest(Object request);

    String source(String source);
    String externalId(String externalId);
}

