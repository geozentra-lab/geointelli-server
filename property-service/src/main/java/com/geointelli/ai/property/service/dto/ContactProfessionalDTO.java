package com.geointelli.ai.property.service.dto;

import java.time.LocalDate;

/**
 * Selectable REALTOR account; private email, phone and Keycloak subject are never listed. Only realtors with a
 * first and a last name are listed, with the verified license that qualifies them.
 *
 * @param id                    local user ID, sent back as professionalUserId of a contact request
 * @param name                  first and last name
 * @param brokerageName         brokerage given with the license; null when none was given
 * @param licenseStatus         always VERIFIED: only realtors with a valid verified license are listed
 * @param licensingState        two-letter state of the license shown: the property's state when propertyId is given
 * @param licenseExpirationDate expiration date of that license; null when the license has none
 * @param match                 the realtor's group for the property asked about (ZIP, COUNTY or STATE); null when
 *                              the list was asked without a property
 */
public record ContactProfessionalDTO(Long id, String name, String brokerageName, String licenseStatus,
                                     String licensingState, LocalDate licenseExpirationDate,
                                     ProfessionalMatch match) {}
