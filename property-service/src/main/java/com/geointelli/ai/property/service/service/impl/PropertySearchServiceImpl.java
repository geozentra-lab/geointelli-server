package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;

import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaSubQuery;
import org.locationtech.jts.geom.Geometry;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.PropertySearchItem;
import com.geointelli.ai.property.service.dto.PropertySearchRequest;
import com.geointelli.ai.property.service.dto.PropertySearchResponse;
import com.geointelli.ai.property.service.entity.Address;
import com.geointelli.ai.property.service.entity.County;
import com.geointelli.ai.property.service.entity.ExtraFeature;
import com.geointelli.ai.property.service.entity.Parcel;
import com.geointelli.ai.property.service.entity.Property;
import com.geointelli.ai.property.service.entity.PropertyValuePrediction;
import com.geointelli.ai.property.service.entity.SearchCurrentListing;
import com.geointelli.ai.property.service.entity.SearchListingObservation;
import com.geointelli.ai.property.service.entity.State;
import com.geointelli.ai.property.service.enums.Amenity;
import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.service.AmenityCoverageService;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.LocationService;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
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
import lombok.extern.slf4j.Slf4j;

/**
 * {@link PropertySearchService} built on JPA Criteria queries: every filter given in the request
 * becomes one SQL predicate, and the same predicates drive both the page query and the count query.
 */
@Slf4j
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
    /** Valuation statuses whose value is shown to users, so the only ones a price filter can match (SCRUM-246). */
    private static final List<String> SHOWN_VALUATION_STATUSES = List.of("supported", "limited");
    /**
     * Answer (503) to a listing filter asked for before the listing tables exist, the same as the listings page's: no
     * match would claim that no property has a listing.
     */
    static final String LISTING_FILTERS_UNAVAILABLE = "Listing data is not available on this server yet";
    /**
     * Answer (503) to an amenity filter set to false before the first pass of {@link AmenityCoverageService} ends:
     * without it, a property without the amenity cannot be told from one whose county publishes nothing.
     */
    static final String AMENITY_FILTERS_PREPARING =
        "Amenity data is being prepared on this server; try again in a few minutes";
    /** Rows a county is first asked for in a search county by county; each further batch doubles (SCRUM-225). */
    private static final int FIRST_COUNTY_BATCH = 50;
    /**
     * Furthest start of a page ({@code page * size}) that a state searched county by county merges: the count limit.
     * The last page offered by the capped total (10,001) starts there at most (page 500 of 20, page 100 of 100), so
     * jumping to it stays fast. A page starting further keeps the single query: merging it reads at least as many rows
     * as the end of the page, in batches from every county, and holds them in memory (page 3,000 of 100 on a test copy
     * of Florida: 310 to 483 queries and 67 to 100 MB), for a search that guests can run too.
     */
    private static final long COUNTY_MERGE_MAX_OFFSET = COUNT_LIMIT;
    private final EntityManager entityManager;
    private final PropertySearchValidationService searchValidation;
    private final LocationService locationService;
    private final PlaceSearchReader places;
    private final AmenityCoverageService amenityCoverage;
    private static final Map<String, String> SORT_FIELDS = Map.of(
        "id", "id", "bedrooms", "bedroomCount", "bathrooms", "bathroomCount",
        "livingAreaSqft", "buildingHeatedArea", "lotSize", "lotSize", "yearBuilt", "yearBuilt");

    @Override
    @Transactional(readOnly = true)
    public PropertySearchResponse search(PropertySearchRequest request) {
        searchValidation.validate(request);
        requireListingTables(request);
        requireAmenityCoverage(request);
        // unknown state (SCRUM-208) or place (SCRUM-219) -> 400, before any query runs
        List<Long> stateCounties = stateCounties(request);
        PlaceFilter place = placeFilter(request);
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        long offset = (long) request.getPage() * request.getSize();
        // One match past the limit tells "more than the limit"; the limit covers the requested page, so a total
        // that is not exact is always beyond this page and the next page is never hidden.
        long countLimit = Math.max(COUNT_LIMIT, offset + request.getSize());
        List<Long> byCounty = searchedCounties(request, stateCounties, place);
        long total = byCounty == null ? countMatches(request, stateCounties, place, null, countLimit + 1, cb)
            : countByCounty(request, place, byCounty, countLimit + 1, cb);
        boolean exact = total <= countLimit;

        List<PropertySearchItem> content = offset >= total ? List.of()
            : byCounty == null ? page(request, stateCounties, place, total, cb)
            : pageByCounty(request, place, byCounty, cb);
        long totalPages = (total + request.getSize() - 1) / request.getSize();
        return new PropertySearchResponse(content, request.getPage(), request.getSize(), total, exact,
            totalPages, request.getPage() == 0, (long) request.getPage() + 1 >= totalPages);
    }

    /**
     * Number of matches, counted no further than {@code limit}: the database stops reading once it has found that
     * many, instead of reading every match as {@code count(*)} does.
     */
    private long countMatches(PropertySearchRequest request, List<Long> stateCounties, PlaceFilter place,
            Long onlyCounty, long limit, CriteriaBuilder cb) {
        JpaCriteriaQuery<Long> query = ((HibernateCriteriaBuilder) cb).createQuery(Long.class);
        JpaSubQuery<Long> matches = query.subquery(Long.class);
        Root<Property> property = matches.from(Property.class);
        Path<Long> id = property.get("id");
        id.alias("id"); // a subquery in FROM needs named columns
        matches.select(id);
        matches.where(predicates(request, stateCounties, place, onlyCounty, matches, property,
            new SearchJoins(property), cb));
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
        query.where(predicates(request, stateCounties, place, null, query, property, joins, cb));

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
                // Equal values in the sort's direction, as the search county by county reads them (SCRUM-225).
                order.add(ascending ? cb.asc(property.get("id")) : cb.desc(property.get("id")));
            }
        }
        query.orderBy(order);
        return bind(entityManager.createQuery(query), place)
            .setFirstResult(Math.toIntExact((long) request.getPage() * request.getSize()))
            .setMaxResults(request.getSize()).getResultList();
    }

    /**
     * Counties to search one by one (SCRUM-225), or null to search with one query. A whole state (the state filter, a
     * picked state, or both: their common counties) with more than one county is searched county by county. Each
     * county then reads its own rows through an index that starts with {@code county_id}, in the requested order,
     * instead of one query that walks the whole table in ID order (a state imported after Florida first reads
     * Florida's 11 million rows) or sorts every match of the state before the first page.
     * <p>
     * The single query is kept when the search is narrower than a state, or when going county by county does not pay:
     * <ul>
     *     <li>a county, a picked city, ZIP code area or neighborhood, or a map area;</li>
     *     <li>a typed city, ZIP code, address or neighborhood ({@link #filtersByTypedPlace});</li>
     *     <li>a price filter ({@link #filtersByPrice});</li>
     *     <li>a listing filter ({@link #filtersByListing});</li>
     *     <li>a page that starts past {@link #COUNTY_MERGE_MAX_OFFSET}.</li>
     * </ul>
     * A county that does not publish an amenity the request filters by ({@link #publishingAll}) is not searched: it
     * has no match.
     */
    private List<Long> searchedCounties(PropertySearchRequest r, List<Long> stateCounties, PlaceFilter place) {
        long offset = (long) r.getPage() * r.getSize();
        if (r.getCountyId() != null || place.countyId() != null || place.outline() != null || r.getMinLon() != null
                || filtersByTypedPlace(r) || filtersByPrice(r) || filtersByListing(r)
                || offset > COUNTY_MERGE_MAX_OFFSET) {
            return null;
        }
        List<Long> counties = stateCounties;
        if (place.stateCounties() != null) {
            Set<Long> picked = Set.copyOf(place.stateCounties());
            counties = counties == null ? place.stateCounties() : counties.stream().filter(picked::contains).toList();
        }
        if (counties != null) counties = publishingAll(r, counties);
        return counties != null && counties.size() > 1 ? counties : null;
    }

    /**
     * Whether the request filters by a place typed as text: {@code city}, {@code zip} or {@code address} (columns of
     * {@code addresses}), or {@code neighborhood} ({@code properties.neighborhood} or its description). Their matches
     * lie in one or a few counties and are found through indexes of their own over the whole table (V27), which the
     * single query reads once. County by county, every county would repeat that lookup, and a county without matches
     * could be read whole: PostgreSQL expects the matches spread over all counties, so when a county is asked for a
     * few rows it walks them in ID order (for a filter on {@code addresses}, joined with the whole addresses index)
     * hoping to find matches early. On a test copy, a whole state with a city took 16 to 30 s county by county and
     * under 1 s in one query.
     */
    private boolean filtersByTypedPlace(PropertySearchRequest r) {
        return hasText(r.getCity()) || hasText(r.getZip()) || hasText(r.getAddress()) || hasText(r.getNeighborhood());
    }

    /**
     * Whether the request filters by the shown ZentraValue ({@code minPrice} or {@code maxPrice}, SCRUM-246). Its
     * matches are found from {@code property_value_predictions}, a table far smaller than {@code properties} (about
     * 400,000 rows against 13.5 million on RDS), which the single query reads once before looking up the matching
     * properties. County by county, every county read that table again: a whole Florida search took about 31 s on RDS
     * (67 counties, page and count), against 0.5 to 3.8 s (count plus page) in one query. Those times were measured
     * while no stored estimate had a valuation status, so no property matched: they show the cost of reading the
     * estimates, not of reading and sorting many matching properties (docs/property-search-total.md, "Price filter").
     */
    private boolean filtersByPrice(PropertySearchRequest r) {
        return r.getMinPrice() != null || r.getMaxPrice() != null;
    }

    /**
     * Whether the request filters by the current listing ({@code minListPrice}, {@code maxListPrice},
     * {@code listingStatus} or {@code priceReduced=true}). Like the price filter, its matches are found from
     * the listing tables, far smaller than {@code properties}, which the single query reads once; county by county,
     * every county would read them again.
     */
    private boolean filtersByListing(PropertySearchRequest r) {
        return r.getMinListPrice() != null || r.getMaxListPrice() != null
            || (r.getListingStatus() != null && !r.getListingStatus().isEmpty())
            || Boolean.TRUE.equals(r.getPriceReduced());
    }

    /**
     * Matches of a state counted county by county, stopping once their sum reaches {@code limit}: a broad state
     * usually asks its first county only. Every county is counted up to the whole limit, not what is left of it:
     * asked for a few rows, PostgreSQL picks a plan that pays only when matches come early, and reads a county without
     * any to its end. The sum is capped at the limit, so the total is the one of {@link #countMatches} over the whole
     * state.
     */
    private long countByCounty(PropertySearchRequest request, PlaceFilter place, List<Long> counties, long limit,
            CriteriaBuilder cb) {
        long counted = 0;
        for (Long county : counties) {
            counted += countMatches(request, null, place, county, limit, cb);
            if (counted >= limit) break;
        }
        return Math.min(counted, limit);
    }

    /**
     * The requested page of a state searched county by county. Each county is read in the requested order through
     * its index (V71), in batches that double, and the counties are merged until the page is complete; a county is
     * never read past the end of the page, at most {@link #COUNTY_MERGE_MAX_OFFSET} plus a page. The order is the one
     * of {@link #page}: by the sort value, properties without it last, equal values by ID in the same direction.
     */
    private List<PropertySearchItem> pageByCounty(PropertySearchRequest request, PlaceFilter place,
            List<Long> counties, CriteriaBuilder cb) {
        boolean ascending = "asc".equalsIgnoreCase(request.getDirection());
        int offset = request.getPage() * request.getSize(); // at most COUNTY_MERGE_MAX_OFFSET
        int needed = offset + request.getSize();
        PriorityQueue<CountyRows> heads =
            new PriorityQueue<>(Comparator.comparing(CountyRows::head, SortedRow.order(ascending)));
        for (Long county : counties) {
            CountyRows rows = new CountyRows(request, place, county, ascending, needed, cb);
            if (rows.head() != null) heads.add(rows);
        }
        List<Long> ids = new ArrayList<>(request.getSize());
        for (int taken = 0; taken < needed && !heads.isEmpty(); taken++) {
            CountyRows rows = heads.poll();
            SortedRow row = rows.next();
            if (taken >= offset) ids.add(row.id());
            if (rows.head() != null) heads.add(rows);
        }
        return findCards(ids);
    }

    /** The value a page is sorted by, or null when it is sorted by ID only. */
    private Expression<?> sortValue(String sortBy, Root<Property> p, CriteriaBuilder cb) {
        if ("id".equals(sortBy)) return null;
        return "yearBuilt".equals(sortBy) ? validYear(p, cb) : p.get(SORT_FIELDS.get(sortBy));
    }

    /**
     * One county's matches in the requested order, read as the merge of {@link #pageByCounty} needs them: first the
     * properties having the sort value, then those without it. Each part is a plain range of the county's index on
     * (county, value, ID), read forwards or backwards, so no part is sorted in memory.
     */
    private final class CountyRows {
        private final PropertySearchRequest request;
        private final PlaceFilter place;
        private final long county;
        private final boolean ascending;
        private final int needed;
        private final CriteriaBuilder cb;
        private final Deque<SortedRow> buffer = new ArrayDeque<>();
        private boolean withoutValue;
        private int readInPart;
        private int readInAll;
        private int batch = FIRST_COUNTY_BATCH;
        private boolean done;

        CountyRows(PropertySearchRequest request, PlaceFilter place, long county, boolean ascending, int needed,
                CriteriaBuilder cb) {
            this.request = request;
            this.place = place;
            this.county = county;
            this.ascending = ascending;
            this.needed = needed;
            this.cb = cb;
        }

        /** The next row in order without taking it, or null when the county has no more. */
        SortedRow head() {
            while (buffer.isEmpty() && !done) read();
            return buffer.peekFirst();
        }

        /** Takes the next row; only called after {@link #head} returned one. */
        SortedRow next() {
            head();
            return buffer.pollFirst();
        }

        @SuppressWarnings("unchecked")
        private void read() {
            int size = Math.min(batch, needed - readInAll);
            if (size <= 0) {
                done = true;
                return;
            }
            var query = cb.createTupleQuery();
            Root<Property> property = query.from(Property.class);
            Path<Long> id = property.get("id");
            Expression<?> value = sortValue(request.getSortBy(), property, cb);
            List<Predicate> where = new ArrayList<>(List.of(
                predicates(request, null, place, county, query, property, new SearchJoins(property), cb)));
            List<Order> order = new ArrayList<>();
            if (value == null) {
                query.multiselect(id);
            } else {
                query.multiselect(id, value);
                where.add(withoutValue ? cb.isNull(value) : cb.isNotNull(value));
                if (!withoutValue) order.add(ascending ? cb.asc(value) : cb.desc(value));
            }
            order.add(ascending ? cb.asc(id) : cb.desc(id));
            query.where(where.toArray(Predicate[]::new)).orderBy(order);
            List<Tuple> rows = bind(entityManager.createQuery(query), place)
                .setFirstResult(readInPart).setMaxResults(size).getResultList();
            for (Tuple row : rows) {
                Comparable<Object> sortedBy = value == null || withoutValue ? null : (Comparable<Object>) row.get(1);
                buffer.add(new SortedRow(row.get(0, Long.class), sortedBy));
            }
            readInPart += rows.size();
            readInAll += rows.size();
            batch = (int) Math.min((long) batch * 2, Integer.MAX_VALUE);
            if (rows.size() < size) {
                if (value == null || withoutValue) {
                    done = true;
                } else {
                    withoutValue = true;
                    readInPart = 0;
                }
            }
        }
    }

    /** A property's ID and the value it is sorted by (null when it has none, or when the page is sorted by ID). */
    private record SortedRow(long id, Comparable<Object> value) {
        /** The order of {@link #page}: by value, without a value last, then by ID, both in the given direction. */
        static Comparator<SortedRow> order(boolean ascending) {
            Comparator<SortedRow> byValue = Comparator.comparing(SortedRow::value,
                Comparator.nullsLast(ascending ? Comparator.<Comparable<Object>>naturalOrder()
                    : Comparator.<Comparable<Object>>reverseOrder()));
            Comparator<SortedRow> byId = Comparator.comparingLong(SortedRow::id);
            return byValue.thenComparing(ascending ? byId : byId.reversed());
        }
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
        requireListingTables(request);
        requireAmenityCoverage(request);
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
        query.where(cb.and(predicates(request, stateCounties, place, null, query, property, new SearchJoins(property),
                cb)),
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

    /**
     * The request's filters. With {@code onlyCounty} (a state searched county by county, SCRUM-225) the state filters
     * become {@code properties.county_id = onlyCounty}, one of the state's counties, so the county's indexes apply.
     */
    private Predicate[] predicates(PropertySearchRequest r, List<Long> stateCounties, PlaceFilter place,
            Long onlyCounty, CommonAbstractCriteria q, Root<Property> p, SearchJoins j, CriteriaBuilder cb) {
        List<Predicate> filters = new ArrayList<>();
        if (r.getCountyId() != null) filters.add(cb.equal(j.county.get("id"), r.getCountyId()));
        if (onlyCounty != null) {
            filters.add(cb.equal(p.get("county").get("id"), onlyCounty));
        } else {
            if (stateCounties != null) filters.add(inCounties(p, stateCounties, cb));
            if (place.stateCounties() != null) filters.add(inCounties(p, place.stateCounties(), cb));
        }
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
        if (r.getMinPrice() != null || r.getMaxPrice() != null) filters.add(shownValueInRange(r, q, p, cb));
        if (filtersByListing(r)) filters.add(currentListingMatches(r, q, p, cb));
        amenities(r, q, p, cb, filters);
        return filters.toArray(Predicate[]::new);
    }

    /**
     * Matches properties whose current listing passes the listing filters: the listing
     * {@code GET /api/properties/id/{id}/listings} shows, one per property ({@link SearchCurrentListing}). Only that
     * listing is tested, so an older listing of the same property never makes it match. Written as
     * {@code properties.id IN (...)}: a property is kept once however many listings it has, so pages and totals hold
     * no duplicates, and PostgreSQL can start from the listings.
     * <ul>
     *     <li>{@code minListPrice}/{@code maxListPrice}: asking price in the range, both bounds inclusive; a listing
     *     without an asking price never matches;</li>
     *     <li>{@code listingStatus}: one of the given statuses;</li>
     *     <li>{@code priceReduced=true}: the asking price is below the first known asking price of the same listing
     *     ({@link #firstAskingPrice}); a listing with a single known price, or none, never matches.</li>
     * </ul>
     */
    private Predicate currentListingMatches(PropertySearchRequest r, CommonAbstractCriteria q, Root<Property> p,
            CriteriaBuilder cb) {
        Subquery<Long> matching = q.subquery(Long.class);
        Root<SearchCurrentListing> current = matching.from(SearchCurrentListing.class);
        List<Predicate> where = new ArrayList<>();
        Expression<BigDecimal> askingPrice = current.get("askingPrice");
        if (r.getMinListPrice() != null || r.getMaxListPrice() != null) {
            where.add(cb.isNotNull(askingPrice));
            range(where, cb, askingPrice, r.getMinListPrice(), r.getMaxListPrice());
        }
        if (r.getListingStatus() != null && !r.getListingStatus().isEmpty()) {
            where.add(current.get("listingStatus").in(
                r.getListingStatus().stream().map(this::upperCaseStatus).distinct().toList()));
        }
        if (Boolean.TRUE.equals(r.getPriceReduced())) {
            where.add(cb.lessThan(askingPrice, firstAskingPrice(matching, current.get("listingId"), cb)));
        }
        matching.select(current.<Long>get("propertyId")).where(where.toArray(Predicate[]::new));
        return p.get("id").in(matching);
    }

    /**
     * The amenity filters (SCRUM-124), read from the county's extra features with the patterns of {@link Amenity}:
     * <ul>
     *     <li>true: the property has an extra feature showing the amenity;</li>
     *     <li>false: its county publishes the amenity ({@link AmenityCoverageService}) and the property has no extra
     *     feature showing it. A property of a county that never publishes the amenity is unknown, so it is left out
     *     of both true and false.</li>
     * </ul>
     * Each filter is a subquery on the property's extra features ({@code EXISTS} or {@code NOT EXISTS}), so a property
     * is returned once however many matching features it has. Both also keep the counties that publish the amenity
     * ({@link #publishing}): for true only once they are known, so a county without the amenity is not read for
     * nothing (on RDS, hasPool=true over a county of 750,000 properties without pool features: 27 s for no match).
     */
    private void amenities(PropertySearchRequest r, CommonAbstractCriteria q, Root<Property> p, CriteriaBuilder cb,
            List<Predicate> filters) {
        for (Amenity amenity : Amenity.values()) {
            Boolean wanted = amenityFilter(r, amenity);
            if (wanted == null) continue;
            publishing(amenity, wanted).ifPresent(counties -> filters.add(
                counties.isEmpty() ? cb.disjunction() : p.get("county").get("id").in(counties)));
            Predicate shown = cb.exists(featuresShowing(amenity, q, p, cb));
            filters.add(wanted ? shown : cb.not(shown));
        }
    }

    /** The property's extra features whose description shows the amenity ({@link Amenity#shownBy}, in SQL). */
    private Subquery<Long> featuresShowing(Amenity amenity, CommonAbstractCriteria q, Root<Property> p,
            CriteriaBuilder cb) {
        Subquery<Long> features = q.subquery(Long.class);
        Root<ExtraFeature> feature = features.from(ExtraFeature.class);
        Expression<String> text = cb.upper(feature.get("description"));
        List<Predicate> where = new ArrayList<>(List.of(cb.equal(feature.get("property"), p),
            matches(text, amenity.include(), cb)));
        if (amenity.exclude() != null) where.add(cb.not(matches(text, amenity.exclude(), cb)));
        features.select(feature.<Long>get("id")).where(where.toArray(Predicate[]::new));
        return features;
    }

    /** {@code regexp_like(text, pattern)}, a function of PostgreSQL (15 and later) and H2 alike. */
    private Predicate matches(Expression<String> text, String pattern, CriteriaBuilder cb) {
        return cb.isTrue(cb.function("regexp_like", Boolean.class, text, cb.literal(pattern)));
    }

    /** The request's value for this amenity: true, false, or null when it does not filter by it. */
    private Boolean amenityFilter(PropertySearchRequest r, Amenity amenity) {
        return switch (amenity) {
            case POOL -> r.getHasPool();
            case SPA -> r.getHasSpa();
            case GARAGE -> r.getHasGarage();
            case FIREPLACE -> r.getHasFireplace();
            case DOCK -> r.getHasDock();
        };
    }

    /**
     * The counties that publish the amenity, to which a filter by it is limited. For false they are required: only
     * called after {@link #requireAmenityCoverage} passed. For true they only spare reading counties without the
     * amenity, so the filter runs without them while they are not computed yet. A county whose first features show the
     * amenity is found by true once the next pass (at most a day later) counts it.
     */
    private Optional<Set<Long>> publishing(Amenity amenity, boolean wanted) {
        Optional<Set<Long>> counties = amenityCoverage.countiesPublishing(amenity);
        if (!wanted && counties.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, AMENITY_FILTERS_PREPARING);
        }
        return counties;
    }

    /** The given counties publishing every amenity the request filters by ({@link #publishing}), in the same order. */
    private List<Long> publishingAll(PropertySearchRequest r, List<Long> counties) {
        List<Long> kept = counties;
        for (Amenity amenity : Amenity.values()) {
            Boolean wanted = amenityFilter(r, amenity);
            if (wanted == null) continue;
            Optional<Set<Long>> publishing = publishing(amenity, wanted);
            if (publishing.isPresent()) kept = kept.stream().filter(publishing.get()::contains).toList();
        }
        return kept;
    }

    /**
     * 503 when an amenity filter is set to false before the publishing counties are known: the first pass of
     * {@link AmenityCoverageService} runs in the background for minutes, started by the first search that needs
     * it. Filters set to true need no such answer and are never refused.
     */
    private void requireAmenityCoverage(PropertySearchRequest r) {
        for (Amenity amenity : Amenity.values()) {
            if (Boolean.FALSE.equals(amenityFilter(r, amenity))
                    && amenityCoverage.countiesPublishing(amenity).isEmpty()) {
                log.info("Amenity filter {}=false refused: the publishing counties are not computed yet",
                    amenity.parameter());
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, AMENITY_FILTERS_PREPARING);
            }
        }
    }

    /**
     * 503 when a listing filter is asked for before its tables exist: V66 ({@code listings}) and V70
     * ({@code listing_property_matches}) for every listing filter, V72 ({@code listing_observations}) for
     * {@code priceReduced}. The listing views are not checked at startup, so the application starts without these
     * tables; only these filters need them, and a search without one never reads them.
     */
    private void requireListingTables(PropertySearchRequest r) {
        if (!filtersByListing(r)) return;
        String missing = !hasTable("listings") ? "V66 (listings)"
            : !hasTable("listing_property_matches") ? "V70 (listing_property_matches)"
            : Boolean.TRUE.equals(r.getPriceReduced()) && !hasTable("listing_observations")
                ? "V72 (listing_observations)" : null;
        if (missing != null) {
            log.warn("Listing filters requested but migration {} is not applied", missing);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, LISTING_FILTERS_UNAVAILABLE);
        }
    }

    /** Whether a table exists in the current schema; {@code information_schema} answers on PostgreSQL and H2 alike. */
    private boolean hasTable(String table) {
        Number found = (Number) entityManager.createNativeQuery("""
                SELECT count(*) FROM information_schema.tables
                WHERE lower(table_name) = :table AND lower(table_schema) = lower(current_schema)""")
            .setParameter("table", table)
            .getSingleResult();
        return found.longValue() > 0;
    }

    /**
     * The first known asking price of a listing (price reduced): the price of its first observation
     * ({@code listing_observations}, V72) that has one. Null when no observation has a price, so the comparison is then
     * never true.
     */
    private Subquery<BigDecimal> firstAskingPrice(Subquery<?> outer, Expression<Long> listingId, CriteriaBuilder cb) {
        JpaSubQuery<BigDecimal> first = (JpaSubQuery<BigDecimal>) outer.subquery(BigDecimal.class);
        Root<SearchListingObservation> observation = first.from(SearchListingObservation.class);
        Expression<BigDecimal> price = observation.get("askingPrice");
        first.select(price).where(cb.equal(observation.get("listingId"), listingId), cb.isNotNull(price));
        first.orderBy(cb.asc(observation.get("id")));
        first.fetch(1);
        return first;
    }

    private String upperCaseStatus(String status) { return status.trim().toUpperCase(Locale.ROOT); }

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
     * Matches properties whose shown ZentraValue lies in the price range (SCRUM-246): the stored estimate of
     * {@code property_value_predictions} with status supported or limited and a price, as the valuation page shows
     * it. Properties without an estimate, or with an unsupported one, never match a price filter.
     */
    private Predicate shownValueInRange(PropertySearchRequest r, CommonAbstractCriteria q, Root<Property> p,
            CriteriaBuilder cb) {
        Subquery<Long> values = q.subquery(Long.class);
        Root<PropertyValuePrediction> value = values.from(PropertyValuePrediction.class);
        Expression<BigDecimal> price = value.get("predictedPrice");
        List<Predicate> where = new ArrayList<>(List.of(cb.equal(value.get("propertyId"), p.get("id")),
            value.get("valuationStatus").in(SHOWN_VALUATION_STATUSES), cb.isNotNull(price)));
        range(where, cb, price, r.getMinPrice(), r.getMaxPrice());
        values.select(value.<Long>get("id")).where(where.toArray(Predicate[]::new));
        return cb.exists(values);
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

    /**
     * The year built when it is a 4-digit year other than 0000, else null. Every constant is a literal, not a bound
     * parameter: the expression must stay identical to the one of idx_properties_county_year_built_id (V71), which
     * PostgreSQL can only use for the very same expression.
     */
    private Expression<String> validYear(Root<Property> p, CriteriaBuilder cb) {
        Expression<String> value = cb.trim(p.<String>get("yearBuilt"));
        Expression<String> unmatched = cb.function("regexp_replace", String.class,
            value, cb.literal("^[0-9]{4}$"), cb.literal(""));
        return cb.<String>selectCase().when(cb.and(cb.equal(cb.length(value), cb.literal(4)),
            cb.equal(unmatched, cb.literal("")), cb.notEqual(value, cb.literal("0000"))), value)
            .otherwise(cb.nullLiteral(String.class));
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
