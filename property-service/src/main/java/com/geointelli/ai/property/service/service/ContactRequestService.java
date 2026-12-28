package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.ContactProfessionalDTO;
import com.geointelli.ai.property.service.dto.ContactResponseDTO;
import com.geointelli.ai.property.service.dto.ContactRequestSubmissionDTO;
import com.geointelli.ai.property.service.dto.CrmPageDTO;
import com.geointelli.ai.property.service.dto.PropertyContactRequest;

/** The controller resolves the requester from the token before entering the service transaction. */
public interface ContactRequestService {
    ContactRequestSubmissionDTO submit(Long requester, PropertyContactRequest request, String idempotencyKey);
    ContactResponseDTO get(Long actor, Long id);

    /**
     * Active realtors a user can contact, newest first, without a location filter.
     *
     * @param page zero-based page
     * @param size page size, 1 to 100
     * @return one page of realtors
     */
    default CrmPageDTO<ContactProfessionalDTO> professionals(int page, int size) {
        return professionals(null, page, size);
    }

    /**
     * Active realtors a user can contact. Without a property, newest first, with no match. With a property, only those
     * holding a verified license valid today in the property's state (SCRUM-250; a property without a county lists
     * none), ranked by service area (ZIP, then COUNTY, then STATE) and, within a group, by answered share of recent
     * contact requests, closed deals and ID (SCRUM-252, see {@code JdbcProfessionalRankingRepository}).
     *
     * @param propertyId optional positive property ID
     * @param page       zero-based page
     * @param size       page size, 1 to 100
     * @return one page of realtors
     * @throws IllegalArgumentException if the property ID is not positive, or the page is invalid
     * @throws org.springframework.web.server.ResponseStatusException 404 if the property does not exist
     */
    CrmPageDTO<ContactProfessionalDTO> professionals(Long propertyId, int page, int size);
}

