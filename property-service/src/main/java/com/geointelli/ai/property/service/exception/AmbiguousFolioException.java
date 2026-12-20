package com.geointelli.ai.property.service.exception;

import java.util.List;
import java.util.stream.Collectors;

import com.geointelli.ai.property.service.repository.FolioTown;

/**
 * A parcel number (folio) asked for without a town exists in several towns of the county (Connecticut assesses property
 * by town, SCRUM-226). Answered 409 with the towns to choose from, so the caller can repeat the request with
 * {@code subdivisionId}.
 */
public class AmbiguousFolioException extends RuntimeException {

    public AmbiguousFolioException(String folio, Long countyId, List<FolioTown> towns) {
        super("Folio " + folio + " exists in several towns of county " + countyId + ": "
                + towns.stream().map(AmbiguousFolioException::label).collect(Collectors.joining(", "))
                + ". Add subdivisionId to choose the town.");
    }

    private static String label(FolioTown town) {
        return town.subdivisionId() == null ? "no town" : town.name() + " (subdivisionId " + town.subdivisionId() + ")";
    }
}
