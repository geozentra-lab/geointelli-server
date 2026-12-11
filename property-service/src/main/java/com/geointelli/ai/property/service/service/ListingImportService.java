package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.ListingDTO;
import com.geointelli.ai.property.service.dto.ListingImportRequest;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO;

import java.util.List;

/**
 * Imports the listing records of an authorized source into the listings table (SCRUM-119, parent SCRUM-50), and
 * reads them back. Matching the listings to our properties is SCRUM-120.
 */
public interface ListingImportService {

    /** Most records in one import request (the collector's limit per query). */
    int MAX_RECORDS = 10_000;
    /** Most rejected records listed one by one in the result. */
    int MAX_REJECTIONS_LISTED = 100;
    /** Most listings returned by {@link #find}. */
    int MAX_LISTINGS = 200;

    /**
     * Normalizes every record and stores it. A listing is found again by its source identifiers (source, property id,
     * listing id), never by its position in the file: a re-import updates the stored row, an identical record changes
     * nothing, a record older than the stored one is not written (by the source's last_update_date, or by the files'
     * collection times when those dates are equal or missing), and a relisting (new listing id) is a new row. Every
     * stored listing the file holds gets the file's collection time as last_seen_at. A record that cannot be stored is
     * rejected with its reason and the others are still imported. The whole import is written in one transaction,
     * with a row in listing_imports.
     *
     * @param request    source code, file name, collection time and raw records
     * @param importedBy user running the import, kept with the import
     * @return the counts and the first rejected records
     * @throws IllegalArgumentException when the request is invalid (400)
     * @throws com.geointelli.ai.property.service.exception.ListingSourceNotFoundException unknown source (404)
     * @throws org.springframework.web.server.ResponseStatusException 409 when the source is not AUTHORIZED, migration
     *                                                                V66 is not applied, or an import of the same
     *                                                                source is running
     */
    ListingImportResultDTO importListings(ListingImportRequest request, String importedBy);

    /**
     * Stored listings of one source, by source property id and/or ZIP code; at least one of them is required.
     *
     * @param sourceCode       listing source code, any letter case
     * @param sourcePropertyId provider property_id; optional
     * @param zipCode          5-digit ZIP code; optional
     * @param limit            most rows, 1 to {@link #MAX_LISTINGS}; null for 50
     * @return the listings, by property and most recent listing first; empty when none
     * @throws IllegalArgumentException when no filter is given, or a value is invalid (400)
     * @throws com.geointelli.ai.property.service.exception.ListingSourceNotFoundException unknown source (404)
     * @throws org.springframework.web.server.ResponseStatusException 409 when migration V66 is not applied
     */
    List<ListingDTO> find(String sourceCode, String sourcePropertyId, String zipCode, Integer limit);
}
