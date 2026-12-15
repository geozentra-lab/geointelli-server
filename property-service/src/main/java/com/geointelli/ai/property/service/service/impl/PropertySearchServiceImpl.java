package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaSubQuery;
import org.locationtech.jts.geom.Geometry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.geointelli.ai.property.service.dto.PropertySearchItem;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.PropertySearchResponse;
import com.geointelli.ai.property.service.entity.Address;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.Parcel;
import com.geointelli.ai.property.service.entity.Property;
import com.geointelli.ai.property.service.entity.State;
import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CommonAbstractCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.ParameterExpression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import lombok.RequiredArgsConstructor;

/**
 * {@link PropertySearchService} built on JPA Criteria queries: every filter given in the request
 * becomes one SQL predicate, and the same predicates drive both the page query and the count query.
 */
@Service
@RequiredArgsConstructor
public class PropertySearchServiceImpl implements PropertySearchService {
    private static final int WGS84_SRID = 4326;
    /**
     * Above this many matches an ID-sorted page walks the primary key and stops at the first page of hits.
     * Below it, matches may sit far into the key, so the planner must collect and top-N sort them instead.
     */
    private static final long INDEX_ORDER_MIN_MATCHES = 10_000;
    /**
     * Matches counted at most, unless the requested page lies further (SCRUM-223). Counting every match of a broad
     * search (all of Florida: 11 million properties) reads the whole properties table; stopping after this many
     * takes about a second. Not below {@link #INDEX_ORDER_MIN_MATCHES}, so the page's order choice is unchanged.
     */
    private static final long COUNT_LIMIT = 10_000;
    /** Query parameter holding the outline of the picked city, ZIP code area or neighborhood (SCRUM-219). */
    private static final String PLACE_OUTLINE = "placeOutline";
    private final EntityManager entityManager;
    private final PropertySearchValidationService searchValidation;
    private final LocationService locationService;
    private final PlaceSearchReader places;
    private static final Map<String, String> SORT_FIELDS = Map.of(
        "id", "id", "bedrooms", "bedroomCount", "bathrooms", "bathroomCount",
        "livingAreaSqft", "buildingHeatedArea", "lotSize", "lotSize", "yearBuilt", "yearBuilt");

    @Override
    @Transactional(readOnly = true)
    public PropertySearchResponse search(PropertySearchRequest request) {
        searchValidation.validate(request);
        // unknown state (SCRUM-208) or place (SCRUM-219) -> 400, before any query runs
        List<Long> stateCounties = stateCounties(request);
        PlaceFilter place = placeFilter(request);
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        long offset = (long) request.getPage() * request.getSize();
        // One match past the limit tells "more than the limit"; the limit covers the requested page, so a total
        // that is not exact is always beyond this page and the next page is never hidden.
        long countLimit = Math.max(COUNT_LIMIT, offset + request.getSize());
        long total = countMatches(request, stateCounties, place, countLimit + 1, cb);
        boolean exact = total <= countLimit;

        List<PropertySearchItem> content =
            offset < total ? page(request, stateCounties, place, total, cb) : List.of();
        long totalPages = (total + request.getSize() - 1) / request.getSize();
        return new PropertySearchResponse(content, request.getPage(), request.getSize(), total, exact,
            totalPages, request.getPage() == 0, (long) request.getPage() + 1 >= totalPages);
    }

    /**
     * Number of matches, counted no further than {@code limit}: the database stops reading once it has found that
     * many, instead of reading every match as {@code count(*)} does.
     */
    private long countMatches(PropertySearchRequest request, List<Long> stateCounties, PlaceFilter place, long limit,
            CriteriaBuilder cb) {
        JpaCriteriaQuery<Long> query = ((HibernateCriteriaBuilder) cb).createQuery(Long.class);
        JpaSubQuery<Long> matches = query.subquery(Long.class);
        Root<Property> property = matches.from(Property.class);
        Path<Long> id = property.get("id");
        id.alias("id"); // a subquery in FROM needs named columns
        matches.select(id);
        matches.where(predicates(request, stateCounties, place, matches, property, new SearchJoins(property), cb));
        // In ID order, as the page reads them: the database then starts from the first match in the primary key (or
        // the county's index), instead of joining a scan of the whole table that is already running elsewhere,
        // which can start past every match and read the rest of the table first.
        matches.orderBy(cb.asc(property.get("id")));
        matches.fetch(limit);
        query.select(cb.count(query.from(matches).get("id")));
        return bind(entityManager.createQuery(query), place).getSingleResult();
    }

    private List<PropertySearchItem> page(PropertySearchRequest request, List<Long> stateCounties, PlaceFilter place,
            long total, CriteriaBuilder cb) {
        var query = cb.createQuery(PropertySearchItem.class);
        Root<Property> property = query.from(Property.class);
        var joins = new SearchJoins(property);
        selectCard(query, property, joins, cb);
        query.where(predicates(request, stateCounties, place, query, property, joins, cb));

        boolean ascending = "asc".equalsIgnoreCase(request.getDirection());
        List<Order> order = new ArrayList<>();
        if ("id".equals(request.getSortBy()) && total > INDEX_ORDER_MIN_MATCHES) {
            // IDs are never null, so a bare ID order returns the same rows and can use the primary key.
            order.add(ascending ? cb.asc(property.get("id")) : cb.desc(property.get("id")));
        } else {
            Expression<?> sort = "yearBuilt".equals(request.getSortBy())
                ? validYear(property, cb) : property.get(SORT_FIELDS.get(request.getSortBy()));
            order.add(cb.asc(cb.<Integer>selectCase().when(cb.isNull(sort), 1).otherwise(0)));
            order.add(ascending ? cb.asc(sort) : cb.desc(sort));
            if (!"id".equals(request.getSortBy())) {
                order.add(cb.asc(property.get("id")));
            }
        }
        query.orderBy(order);
        return bind(entityManager.createQuery(query), place)
            .setFirstResult(Math.toIntExact((long) request.getPage() * request.getSize()))
            .setMaxResults(request.getSize()).getResultList();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public List<PropertySearchItem> findRecommendationCandidates(List<Long> countyIds, int limit) {
        if (countyIds == null || countyIds.isEmpty() || countyIds.size() > 20
                || countyIds.stream().anyMatch(id -> id == null || id <= 0)
                || limit < 1 || limit > 50) {
            throw new IllegalArgumentException("Expected 1 to 20 county IDs and a limit between 1 and 50");
        }
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<PropertySearchItem> query = cb.createQuery(PropertySearchItem.class);
        Root<Property> property = query.from(Property.class);
        SearchJoins joins = new SearchJoins(property);
        selectCard(query, property, joins, cb);
        query.where(joins.county.get("id").in(countyIds));
        query.orderBy(cb.asc(property.get("id")));
        return entityManager.createQuery(query).setMaxResults(limit).getResultList();
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public List<PropertySearchItem> findCards(List<Long> propertyIds) {
        if (propertyIds.size() > 100) {
            throw new IllegalArgumentException("At most 100 property IDs can be loaded at once");
        }
        if (propertyIds.isEmpty()) return List.of();
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<PropertySearchItem> query = cb.createQuery(PropertySearchItem.class);
        Root<Property> property = query.from(Property.class);
        selectCard(query, property, new SearchJoins(property), cb);
        query.where(property.get("id").in(propertyIds));
        Map<Long, PropertySearchItem> byId = new HashMap<>();
        entityManager.createQuery(query).getResultList().forEach(card -> byId.put(card.id(), card));
        return propertyIds.stream().map(byId::get).filter(Objects::nonNull).toList();
    }

    /** Keeps search, recommendations and address search on the same lightweight property-card contract. */
    private void selectCard(CriteriaQuery<PropertySearchItem> query, Root<Property> property,
            SearchJoins joins, CriteriaBuilder cb) {
        query.select(cb.construct(PropertySearchItem.class,
            property.get("id"), property.get("folio"), joins.county.get("id"), joins.county.get("name"),
            joins.state.get("code"), joins.state.get("name"), joins.address.get("address"),
            joins.address.get("city"), joins.address.get("zip"), property.get("dorCode"),
            property.get("dorDescription"), property.get("bedroomCount"), property.get("bathroomCount"),
            property.get("buildingHeatedArea"), property.get("lotSize"), property.get("yearBuilt"),
            property.get("neighborhood"), property.get("neighborhoodDescription")));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findMatchingIds(PropertySearchRequest request, long afterPropertyId, int limit) {
        searchValidation.validate(request);
        if (afterPropertyId < 0 || limit < 1 || limit > 1000) {
            throw new IllegalArgumentException("Invalid property ID cursor or batch size");
        }
        List<Long> stateCounties;
        PlaceFilter place;
        try {
            stateCounties = stateCounties(request);
            place = placeFilter(request);
        } catch (IllegalArgumentException unknownStateOrPlace) {
            // a saved search or alert stored before the state check existed, or whose place is no longer loaded,
            // matched nothing; keep it that way instead of failing the background run
            return List.of();
        }
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        var query = cb.createQuery(Long.class);
        Root<Property> property = query.from(Property.class);
        query.select(property.get("id")).distinct(true);
        query.where(cb.and(predicates(request, stateCounties, place, query, property, new SearchJoins(property), cb)),
            cb.greaterThan(property.get("id"), afterPropertyId));
        query.orderBy(cb.asc(property.get("id")));
        return bind(entityManager.createQuery(query), place).setMaxResults(limit).getResultList();
    }

    /**
     * IDs of the counties of the state named by the {@code state} filter (code or name, any case), or null when no
     * state is given. A state filters by its counties: see {@link #inCounties}.
     *
     * @throws IllegalArgumentException (answered 400) when no state has this code or name
     */
    private List<Long> stateCounties(PropertySearchRequest r) {
        return hasText(r.getState()) ? places.countyIdsOfState(locationService.requireState(r.getState()).getId())
            : null;
    }

    /**
     * The place picked in the map search (SCRUM-219): a state or county by its id, any other place by its outline.
     * None when the request names no place.
     *
     * @throws IllegalArgumentException (answered 400) when the type or id is invalid, the place is unknown, or its
     *                                  boundaries are not loaded on this server
     */
    private PlaceFilter placeFilter(PropertySearchRequest r) {
        if (!hasText(r.getPlaceType()) && !hasText(r.getPlaceId())) return PlaceFilter.NONE;
        if (!hasText(r.getPlaceType()) || !hasText(r.getPlaceId())) {
            throw new IllegalArgumentException("placeType and placeId must be given together");
        }
        PlaceType type = PlaceType.parse(r.getPlaceType());
        String id = type.normalizeId(r.getPlaceId());
        return switch (type) {
            case STATE ->
                new PlaceFilter(places.countyIdsOfState(locationService.requireState(id).getId()), null, null);
            case COUNTY -> new PlaceFilter(null, places.countyId(id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown county: " + id)), null);
            case CITY, ZIP, NEIGHBORHOOD -> {
                if (!places.hasTable(type.outlineTable())) {
                    throw new IllegalArgumentException("No " + type.plural() + " are loaded on this server");
                }
                yield new PlaceFilter(null, null, places.outline(type, id)
                    .orElseThrow(() -> new IllegalArgumentException("Unknown " + type.label() + ": " + id)));
            }
        };
    }

    /** Binds the outline of the picked place, when the query filters by one. */
    private <T> TypedQuery<T> bind(TypedQuery<T> query, PlaceFilter place) {
        return place.outline() == null ? query : query.setParameter(PLACE_OUTLINE, place.outline());
    }

    private Predicate[] predicates(PropertySearchRequest r, List<Long> stateCounties, PlaceFilter place,
            CommonAbstractCriteria q, Root<Property> p, SearchJoins j, CriteriaBuilder cb) {
        List<Predicate> filters = new ArrayList<>();
        if (r.getCountyId() != null) filters.add(cb.equal(j.county.get("id"), r.getCountyId()));
        if (stateCounties != null) filters.add(inCounties(p, stateCounties, cb));
        if (place.stateCounties() != null) filters.add(inCounties(p, place.stateCounties(), cb));
        if (place.countyId() != null) filters.add(cb.equal(j.county.get("id"), place.countyId()));
        if (place.outline() != null) filters.add(inOutline(q, p, cb));
        equalText(filters, cb, j.address.get("city"), r.getCity());
        equalText(filters, cb, j.address.get("zip"), r.getZip());
        equalText(filters, cb, p.get("dorDescription"), r.getPropertyType());
        equalText(filters, cb, p.get("dorCode"), r.getDorCode());
        if (hasText(r.getAddress())) {
            String literal = normalized(r.getAddress()).replace("\\", "\\\\")
                .replace("%", "\\%").replace("_", "\\_");
            // ILIKE on the bare column shares the trigram index used by address suggestions.
            filters.add(((HibernateCriteriaBuilder) cb).ilike(j.address.get("address"), "%" + literal + "%", '\\'));
        }
        if (hasText(r.getNeighborhood())) {
            String neighborhood = normalized(r.getNeighborhood());
            filters.add(cb.or(cb.equal(cb.lower(p.get("neighborhood")), neighborhood),
                cb.equal(cb.lower(p.get("neighborhoodDescription")), neighborhood)));
        }
        range(filters, cb, p.get("bedroomCount"), r.getMinBedrooms(), r.getMaxBedrooms());
        range(filters, cb, p.get("bathroomCount"), r.getMinBathrooms(), r.getMaxBathrooms());
        range(filters, cb, p.get("buildingHeatedArea"), r.getMinLivingAreaSqft(), r.getMaxLivingAreaSqft());
        if (r.getMinYearBuilt() != null || r.getMaxYearBuilt() != null) {
            Expression<String> year = validYear(p, cb);
            if (r.getMinYearBuilt() != null) filters.add(cb.greaterThanOrEqualTo(year, year(r.getMinYearBuilt())));
            if (r.getMaxYearBuilt() != null) filters.add(cb.lessThanOrEqualTo(year, year(r.getMaxYearBuilt())));
        }
        if (r.getMinLotSize() != null) filters.add(cb.ge(p.<Double>get("lotSize"), r.getMinLotSize().doubleValue()));
        if (r.getMaxLotSize() != null) filters.add(cb.le(p.<Double>get("lotSize"), r.getMaxLotSize().doubleValue()));
        if (r.getMinLon() != null) filters.add(inBoundingBox(r, q, p, cb));
        return filters.toArray(Predicate[]::new);
    }

    /**
     * Properties in one of these counties: a state filters by its counties (SCRUM-227). The list is compared with
     * {@code properties.county_id} itself, so PostgreSQL estimates the share of the state from that column's
     * statistics. Through the joined {@code states} row it estimated by number of counties: Florida, 67 of 3,144
     * counties but 95% of the properties, was taken for 2%, and the limited count read and sorted the whole table
     * (21 s on RDS instead of 0.2 s). Not through the joined {@code counties} row either: PostgreSQL carries a single
     * value across a join, not a list. A state without counties matches nothing.
     */
    private Predicate inCounties(Root<Property> p, List<Long> counties, CriteriaBuilder cb) {
        return counties.isEmpty() ? cb.disjunction() : p.get("county").get("id").in(counties);
    }

    /**
     * Matches properties having at least one parcel whose geometry intersects the request's bounding box.
     * Properties without parcel geometry never match.
     */
    private Predicate inBoundingBox(PropertySearchRequest r, CommonAbstractCriteria q, Root<Property> p,
            CriteriaBuilder cb) {
        Expression<Geometry> box = cb.function("st_makeenvelope", Geometry.class,
            cb.literal(r.getMinLon().doubleValue()), cb.literal(r.getMinLat().doubleValue()),
            cb.literal(r.getMaxLon().doubleValue()), cb.literal(r.getMaxLat().doubleValue()), cb.literal(WGS84_SRID));
        Subquery<Long> parcels = q.subquery(Long.class);
        Root<Parcel> parcel = parcels.from(Parcel.class);
        parcels.select(parcel.<Long>get("id")).where(cb.equal(parcel.get("property"), p),
            cb.isTrue(cb.function("st_intersects", Boolean.class, parcel.get("geom"), box)));
        return cb.exists(parcels);
    }

    /**
     * Matches properties having a parcel whose interior point lies in the picked place's outline (SCRUM-219), so a
     * parcel on a boundary belongs to one place only. The first test lets the parcels' spatial index find the
     * candidates; properties without parcel geometry never match.
     */
    private Predicate inOutline(CommonAbstractCriteria q, Root<Property> p, CriteriaBuilder cb) {
        ParameterExpression<Geometry> outline = cb.parameter(Geometry.class, PLACE_OUTLINE);
        Subquery<Long> parcels = q.subquery(Long.class);
        Root<Parcel> parcel = parcels.from(Parcel.class);
        Expression<Geometry> interiorPoint = cb.function("st_pointonsurface", Geometry.class, parcel.get("geom"));
        parcels.select(parcel.<Long>get("id")).where(cb.equal(parcel.get("property"), p),
            cb.isTrue(cb.function("st_intersects", Boolean.class, parcel.get("geom"), outline)),
            cb.isTrue(cb.function("st_intersects", Boolean.class, outline, interiorPoint)));
        return cb.exists(parcels);
    }

    private Expression<String> validYear(Root<Property> p, CriteriaBuilder cb) {
        Expression<String> value = cb.trim(p.<String>get("yearBuilt"));
        Expression<String> unmatched = cb.function("regexp_replace", String.class,
            value, cb.literal("^[0-9]{4}$"), cb.literal(""));
        return cb.<String>selectCase().when(cb.and(cb.equal(cb.length(value), 4),
            cb.equal(unmatched, ""), cb.notEqual(value, "0000")), value).otherwise(cb.nullLiteral(String.class));
    }

    private void equalText(List<Predicate> filters, CriteriaBuilder cb, Expression<String> field, String value) {
        if (hasText(value)) filters.add(cb.equal(cb.lower(field), normalized(value)));
    }

    private void range(List<Predicate> filters, CriteriaBuilder cb, Expression<BigDecimal> field,
            BigDecimal min, BigDecimal max) {
        if (min != null) filters.add(cb.greaterThanOrEqualTo(field, min));
        if (max != null) filters.add(cb.lessThanOrEqualTo(field, max));
    }

    private boolean hasText(String value) { return value != null && !value.isBlank(); }

    private String normalized(String value) { return value.trim().toLowerCase(Locale.ROOT); }

    private String year(int value) { return String.format(Locale.ROOT, "%04d", value); }

    /**
     * Filter of a picked place: at most one of the three is set; none when no place is picked. A state is given by
     * the IDs of its counties ({@link #inCounties}).
     */
    private record PlaceFilter(List<Long> stateCounties, Long countyId, Geometry outline) {
        static final PlaceFilter NONE = new PlaceFilter(null, null, null);
    }

    private static final class SearchJoins {
        final Join<Property, Address> address;
        final Join<Property, County> county;
        final Join<County, State> state;

        SearchJoins(Root<Property> property) {
            address = property.join("address", JoinType.LEFT);
            county = property.join("county", JoinType.LEFT);
            state = county.join("state", JoinType.LEFT);
        }
    }
}
