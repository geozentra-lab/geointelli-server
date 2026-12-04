package com.geointelli.ai.property.service.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.geointelli.ai.property.service.dto.ListingRecord;

import java.util.Set;

/**
 * Turns one raw record of the listing source into the columns of the listings table (SCRUM-119), following the
 * mapping of SCRUM-118 (docs/listing-source-field-mapping.md). Reads only the given record: no database access.
 */
public interface ListingNormalizationService {

    /**
     * Normalizes one raw record. The list price goes to the asking price and the last sold price to its own field,
     * never mixed; the price per square foot is kept only for FOR_SALE and PENDING; a missing value stays null, never
     * 0; financing tags, the description text, photos and advertisers are not kept.
     *
     * @param raw              one JSON object as saved by the collector
     * @param supportedCounties 5-digit FIPS codes of the counties we hold; a record outside them is not supported
     * @return the normalized record
     * @throws com.geointelli.ai.property.service.exception.InvalidListingRecordException when the record cannot be
     *         stored; the exception carries the reason and which field is wrong
     */
    ListingRecord normalize(JsonNode raw, Set<String> supportedCounties);
}
