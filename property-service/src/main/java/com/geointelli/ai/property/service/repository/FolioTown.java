package com.geointelli.ai.property.service.repository;

/**
 * A town in which a parcel number (folio) exists within a county (SCRUM-226). Both values are null for properties
 * without a town (every county that has no towns, such as in Florida or Arizona).
 *
 * @param subdivisionId the town ({@code county_subdivisions.id}), or null
 * @param name its name, or null
 */
public record FolioTown(Long subdivisionId, String name) {
}
