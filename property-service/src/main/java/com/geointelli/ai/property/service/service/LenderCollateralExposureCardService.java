package com.geointelli.ai.property.service.service;

import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO;

/**
 * Collateral and geographic exposure card of the lender dashboard (SCRUM-115): the collateral analysis of each
 * application in progress (SCRUM-180 / SCRUM-181), added up for the organization.
 */
public interface LenderCollateralExposureCardService {

    /**
     * Builds the card for one organization the current user belongs to. Only the applications of that organization
     * are read, the most recent ones first, at most {@link LenderCollateralExposureCardDTO#MAX_APPLICATIONS}. An
     * application whose analysis fails is counted in failedApplications and left out of the other figures.
     *
     * @param actor          ID of the current user
     * @param organizationId organization whose applications are summarised
     * @return the card; status EMPTY when the organization has no application in progress, ERROR when none could
     *         be analysed, always with the disclaimer
     * @throws IllegalArgumentException if organizationId is missing or not positive (400)
     * @throws org.springframework.web.server.ResponseStatusException 404 if the organization does not exist or the
     *                                                                user is not a member
     */
    LenderCollateralExposureCardDTO getCard(Long actor, Long organizationId);
}
