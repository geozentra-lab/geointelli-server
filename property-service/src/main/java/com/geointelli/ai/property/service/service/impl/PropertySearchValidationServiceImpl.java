package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

/** Applies the same rules before querying properties or saving a reusable search definition. */
@Service
public class PropertySearchValidationServiceImpl implements PropertySearchValidationService {
    private static final Set<String> SORT_FIELDS = Set.of(
        "id", "bedrooms", "bathrooms", "livingAreaSqft", "lotSize", "yearBuilt");
    /** SCRUM-123: listing statuses a search can ask for: the ones stored in listings (V66). */
    private static final Set<String> LISTING_STATUSES = Set.of("FOR_SALE", "PENDING", "SOLD", "OFF_MARKET", "OTHER");
    private final Validator validator;

    public PropertySearchValidationServiceImpl(Validator validator) {
        this.validator = validator;
    }

    @Override
    public void validate(PropertySearchRequest request) {
        if (request == null) throw new IllegalArgumentException("Search filters are required");
        for (ConstraintViolation<PropertySearchRequest> violation : validator.validate(request)) {
            throw new IllegalArgumentException(violation.getPropertyPath() + ": " + violation.getMessage());
        }
        if ((long) request.getPage() * request.getSize() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Search offset must fit an integer");
        }
        if (request.getSortBy() == null || !SORT_FIELDS.contains(request.getSortBy())) {
            throw new IllegalArgumentException("sortBy must be id, bedrooms, bathrooms, livingAreaSqft, lotSize or yearBuilt");
        }
        if (!"asc".equalsIgnoreCase(request.getDirection()) && !"desc".equalsIgnoreCase(request.getDirection())) {
            throw new IllegalArgumentException("direction must be asc or desc");
        }
        checkRange("bedrooms", request.getMinBedrooms(), request.getMaxBedrooms());
        checkRange("bathrooms", request.getMinBathrooms(), request.getMaxBathrooms());
        checkRange("living area", request.getMinLivingAreaSqft(), request.getMaxLivingAreaSqft());
        if (request.getMinYearBuilt() != null && request.getMaxYearBuilt() != null
                && request.getMinYearBuilt() > request.getMaxYearBuilt()) {
            throw new IllegalArgumentException("minYearBuilt must not exceed maxYearBuilt");
        }
        checkRange("lot size", request.getMinLotSize(), request.getMaxLotSize());
        checkRange("price", request.getMinPrice(), request.getMaxPrice());
        checkRange("listing price", request.getMinListPrice(), request.getMaxListPrice());
        checkListingStatuses(request.getListingStatus());
        checkBoundingBox(request);
        checkPlace(request);
    }

    /**
     * SCRUM-123: every listing status is one the listings table stores. FOR_RENT is never stored (rentals are rejected
     * by the import), so it is refused rather than silently matching nothing.
     */
    private void checkListingStatuses(List<String> statuses) {
        if (statuses == null) return;
        for (String status : statuses) {
            if (status == null || !LISTING_STATUSES.contains(status.trim().toUpperCase(Locale.ROOT))) {
                throw new IllegalArgumentException(
                    "listingStatus must be FOR_SALE, PENDING, SOLD, OFF_MARKET or OTHER");
            }
        }
    }

    /** SCRUM-219: placeType and placeId come together, and the id has the format of its type. */
    private void checkPlace(PropertySearchRequest request) {
        boolean type = request.getPlaceType() != null && !request.getPlaceType().isBlank();
        boolean id = request.getPlaceId() != null && !request.getPlaceId().isBlank();
        if (type != id) throw new IllegalArgumentException("placeType and placeId must be given together");
        if (type) PlaceType.parse(request.getPlaceType()).normalizeId(request.getPlaceId());
    }

    private void checkBoundingBox(PropertySearchRequest request) {
        long given = Stream.of(request.getMinLon(), request.getMinLat(), request.getMaxLon(), request.getMaxLat())
            .filter(Objects::nonNull).count();
        if (given == 0) return;
        if (given < 4) throw new IllegalArgumentException("minLon, minLat, maxLon and maxLat must be given together");
        if (request.getMinLon().compareTo(request.getMaxLon()) >= 0
                || request.getMinLat().compareTo(request.getMaxLat()) >= 0) {
            throw new IllegalArgumentException("Invalid bounding box: require minLon < maxLon and minLat < maxLat"
                + " (boxes crossing the antimeridian are not supported)");
        }
    }

    private void checkRange(String field, BigDecimal min, BigDecimal max) {
        if ((min != null && min.signum() < 0) || (max != null && max.signum() < 0)
                || (min != null && max != null && min.compareTo(max) > 0)) {
            throw new IllegalArgumentException("Invalid " + field + " range: require 0 <= minimum <= maximum");
        }
    }
}
