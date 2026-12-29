package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.RealtorServiceZipsDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsRequest;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionsDTO;

/**
 * The ZIP codes the current realtor works in (SCRUM-251). The service area is the realtor's own choice and needs no
 * admin review; it is kept apart from the license, which decides which ZIPs may be chosen and whether they count.
 */
public interface RealtorServiceZipService {

    /** The most ZIPs one realtor may store, after counties are expanded. */
    int MAX_ZIPS = 50;

    /** The most suggestions given at once (SCRUM-253). */
    int MAX_SUGGESTIONS = 50;

    /**
     * Returns the current realtor's stored ZIPs, each with its state, county names and whether it counts today.
     *
     * @return the stored ZIPs; {@code skipped} is always empty
     */
    RealtorServiceZipsDTO getMine();

    /**
     * Replaces the current realtor's list. Only what is added is checked against the licenses: a ZIP already stored
     * may stay whatever its state's license (it just does not count meanwhile), so a list that only keeps or removes
     * stored ZIPs, or clears them, needs no valid license. Each county adds its ZIP areas; those in a state without a
     * valid license are left out and returned in {@code skipped}, unless they are already stored. A ZIP kept from the
     * old list keeps its date.
     *
     * @param request the new ZIPs and counties
     * @return the stored list and the skipped county ZIPs
     * @throws IllegalArgumentException when an added ZIP is unknown (no ZIP area loaded) or lies in a state without a
     *                                  valid license, a county is unknown, lies in such a state, has no FIPS code or
     *                                  no ZIP area loaded, or the list has more than {@link #MAX_ZIPS} ZIPs (400)
     * @throws org.springframework.web.server.ResponseStatusException 409 when the request adds a ZIP or a county and
     *                                  the realtor holds no VERIFIED, unexpired license
     */
    RealtorServiceZipsDTO replaceMine(RealtorServiceZipsRequest request);

    /**
     * Suggests service ZIPs to the current realtor from what GeoZentra already stores about them (SCRUM-253): the
     * ZIPs of their deals' properties (newest deal first), then the ZIP areas of their target counties, then the ZIPs
     * of their leads' properties (newest lead first). Cancelled deals and lost leads are left out. Only ZIPs in a
     * state where the realtor holds a VERIFIED, unexpired license are suggested, never a ZIP already in their list,
     * each ZIP once (with its first source) and at most {@link #MAX_SUGGESTIONS}. Nothing is stored.
     *
     * @return the suggestions; empty (not an error) when the realtor has no data or no valid license
     */
    ServiceZipSuggestionsDTO suggestMine();
}
