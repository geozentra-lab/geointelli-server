package com.geointelli.ai.property.service.dto;

/**
 * Selectable REALTOR account; private email, phone and Keycloak subject are never listed.
 *
 * @param id    the realtor's user ID
 * @param name  display name
 * @param match SCRUM-252: the realtor's group for the property asked about (ZIP, COUNTY or STATE); null when the list
 *              was asked without a property
 */
public record ContactProfessionalDTO(Long id, String name, ProfessionalMatch match) {}
