package com.geointelli.ai.property.service.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.ListingMatchCoverageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchDTO;
import com.geointelli.ai.property.service.dto.ListingMatchPageDTO;
import com.geointelli.ai.property.service.dto.ListingMatchRunResultDTO;
import com.geointelli.ai.property.service.entity.ListingMatchMethod;
import com.geointelli.ai.property.service.entity.ListingMatchReason;
import com.geointelli.ai.property.service.entity.ListingMatchStatus;
import com.geointelli.ai.property.service.exception.ListingSourceNotFoundException;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.AddressCandidate;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.CountyRef;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.ListingToMatch;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.MatchRow;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.ParcelOwner;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.StoredMatch;
import com.geointelli.ai.property.service.repository.ListingMatchJdbcRepository.SubdivisionRef;
import com.geointelli.ai.property.service.repository.ListingSourceRepository;
import com.geointelli.ai.property.service.service.ListingMatchingService;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Checks the listings in batches by id, decides an outcome for each one from its county, address and coordinates,
 * merges it with the stored outcome (an existing link is never replaced silently) and writes each batch in its own
 * transaction, so a long run keeps what it has done. One run at a time in this service instance. A checked listing is
 * selected again only when it changes or a recheck asks for it, so repeated runs move on to the next listings.
 *
 * <p>The decision, for one listing:
 * <ol>
 *   <li>The county comes from the listing's county FIPS, a stable code; unknown FIPS: UNRESOLVED COUNTY_NOT_FOUND.</li>
 *   <li>Address candidates: properties of that county whose address has the listing's house number and ZIP, then the
 *       same street (name, type, direction) and unit after normalization. Parcel evidence: properties owning a parcel
 *       of that county that contains the listing's point. More than {@link ListingMatchJdbcRepository#MAX_CANDIDATES}
 *       of either: AMBIGUOUS TOO_MANY_CANDIDATES, since a cut list could hide the right property or a second one.</li>
 *   <li>Town-scoped county (type REGION, or a candidate with a town): the towns of the candidates must be known,
 *       towns of this region, and one single town; otherwise UNRESOLVED or AMBIGUOUS with the reason. The city name
 *       and the ZIP code are recorded as a hint only and never select a town.</li>
 *   <li>One address candidate, confirmed or not contradicted by the parcel: MATCHED, unless the listing has no unit
 *       and the candidate is a building with units (AMBIGUOUS SEVERAL_PROPERTIES). Several, unless the parcel leaves
 *       exactly one: AMBIGUOUS. A parcel alone: AMBIGUOUS PARCEL_ONLY. Nothing: UNMATCHED NO_PROPERTY.</li>
 * </ol>
 */
@Slf4j
@Service
public class ListingMatchingServiceImpl implements ListingMatchingService {

    static final String MATCHES_TABLE = "listing_property_matches";
    static final String REGION = "REGION";
    /** Listings per batch: per transaction, and per lookup of stored outcomes. */
    static final int BATCH_SIZE = 200;
    /** Most candidate property ids kept for review on one listing. */
    static final int MAX_STORED_CANDIDATES = 100;

    private final ListingMatchJdbcRepository repository;
    private final ListingSourceRepository sources;
    private final ReferenceDataScopeService scopes;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;
    private final Clock clock = Clock.systemUTC();
    private final AtomicBoolean running = new AtomicBoolean();

    public ListingMatchingServiceImpl(ListingMatchJdbcRepository repository, ListingSourceRepository sources,
                                      ReferenceDataScopeService scopes, ObjectMapper objectMapper,
                                      PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.sources = sources;
        this.scopes = scopes;
        this.objectMapper = objectMapper;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** {@inheritDoc} */
    @Override
    public ListingMatchRunResultDTO run(String sourceCode, String countyFips, Boolean recheckMatched,
                                       Boolean recheckUnmatched, Long afterListingId, Integer maxListings) {
        String source = sourceCode(sourceCode);
        String fips = countyFips(countyFips);
        int max = maxListings == null ? DEFAULT_MAX_LISTINGS : maxListings;
        if (max < 1 || max > MAX_LISTINGS) {
            throw new IllegalArgumentException("maxListings must be between 1 and " + MAX_LISTINGS);
        }
        long after = afterListingId == null ? 0 : afterListingId;
        if (after < 0) {
            throw new IllegalArgumentException("afterListingId must be 0 or more");
        }
        Recheck recheck = new Recheck(Boolean.TRUE.equals(recheckMatched), Boolean.TRUE.equals(recheckUnmatched));
        requireMigrations();
        if (!running.compareAndSet(false, true)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A matching run is already going on; try again when it ends");
        }
        try {
            return runBatches(source, fips, recheck, after, max);
        } finally {
            running.set(false);
        }
    }

    // ------------------------------------------------------------------------------------------------ the run

    private ListingMatchRunResultDTO runBatches(String source, String fips, Recheck recheck, long after, int max) {
        Instant startedAt = now();
        Context context = new Context();
        Map<ListingMatchStatus, Integer> byStatus = new EnumMap<>(ListingMatchStatus.class);
        Map<ListingMatchReason, Long> byReason = new EnumMap<>(ListingMatchReason.class);
        int checked = 0;
        int newlyMatched = 0;
        long afterId = after;
        while (checked < max) {
            List<ListingToMatch> batch = repository.listingsToCheck(source, fips, recheck.matched(),
                    recheck.unmatched(), afterId, Math.min(BATCH_SIZE, max - checked));
            if (batch.isEmpty()) {
                break;
            }
            Map<Long, StoredMatch> stored = repository.storedMatches(batch.stream().map(ListingToMatch::id).toList());
            Instant now = now();
            List<MatchRow> rows = new ArrayList<>(batch.size());
            for (ListingToMatch listing : batch) {
                Outcome outcome = decide(listing, context);
                StoredMatch before = stored.get(listing.id());
                MatchRow row = merge(listing, outcome, before, now);
                rows.add(row);
                ListingMatchStatus status = ListingMatchStatus.valueOf(row.status());
                byStatus.merge(status, 1, Integer::sum);
                if (row.reason() != null) {
                    byReason.merge(ListingMatchReason.valueOf(row.reason()), 1L, Long::sum);
                }
                if (status == ListingMatchStatus.MATCHED && (before == null || before.propertyId() == null)) {
                    newlyMatched++;
                }
            }
            transaction.executeWithoutResult(tx -> repository.save(rows, now));
            checked += batch.size();
            afterId = batch.get(batch.size() - 1).id();
        }
        boolean more = checked >= max
                && repository.moreToCheck(source, fips, recheck.matched(), recheck.unmatched(), afterId);
        List<ListingMatchRunResultDTO.ReasonCount> reasons = byReason.entrySet().stream()
                .map(e -> new ListingMatchRunResultDTO.ReasonCount(e.getKey().name(), e.getValue())).toList();
        log.info("Listing matching run: {} checked, {} matched ({} new), last listing {}, more={}", checked,
                byStatus.getOrDefault(ListingMatchStatus.MATCHED, 0), newlyMatched, afterId, more);
        return new ListingMatchRunResultDTO(source, fips, recheck.matched(), recheck.unmatched(), after,
                checked == 0 ? null : afterId, startedAt, now(), checked,
                byStatus.getOrDefault(ListingMatchStatus.MATCHED, 0), newlyMatched,
                byStatus.getOrDefault(ListingMatchStatus.CONFLICT, 0),
                byStatus.getOrDefault(ListingMatchStatus.AMBIGUOUS, 0),
                byStatus.getOrDefault(ListingMatchStatus.UNMATCHED, 0),
                byStatus.getOrDefault(ListingMatchStatus.UNRESOLVED, 0), reasons, more);
    }

    /**
     * The row to store: the new outcome, unless the listing is already linked. A link stays when the new outcome links
     * the same property; otherwise the link, its town and method are kept, the status becomes CONFLICT and the new
     * outcome is recorded in the evidence and candidates for review.
     */
    MatchRow merge(ListingToMatch listing, Outcome outcome, StoredMatch before, Instant now) {
        if (before != null && before.propertyId() != null) {
            if (outcome.status() == ListingMatchStatus.MATCHED
                    && before.propertyId().equals(outcome.propertyId())) {
                return row(listing, outcome, before.matchedAt());
            }
            Map<String, Object> evidence = new LinkedHashMap<>(outcome.evidence());
            Map<String, Object> latest = new LinkedHashMap<>();
            latest.put("status", outcome.status().name());
            latest.put("reason", outcome.reason() == null ? null : outcome.reason().name());
            latest.put("propertyId", outcome.propertyId());
            evidence.put("latestOutcome", latest);
            List<Long> candidates = outcome.propertyId() != null ? List.of(outcome.propertyId())
                    : outcome.candidates();
            return new MatchRow(listing.id(), ListingMatchStatus.CONFLICT.name(),
                    ListingMatchReason.EXISTING_LINK_CONFLICT.name(), before.propertyId(), before.subdivisionId(),
                    before.method(), candidates, json(evidence), before.matchedAt(), listing.updatedAt());
        }
        return row(listing, outcome, outcome.status() == ListingMatchStatus.MATCHED ? now : null);
    }

    private MatchRow row(ListingToMatch listing, Outcome outcome, Instant matchedAt) {
        return new MatchRow(listing.id(), outcome.status().name(),
                outcome.reason() == null ? null : outcome.reason().name(), outcome.propertyId(),
                outcome.subdivisionId(), outcome.method() == null ? null : outcome.method().name(),
                outcome.candidates(), json(outcome.evidence()), matchedAt, listing.updatedAt());
    }

    // ------------------------------------------------------------------------------------------------ the decision

    /** The outcome for one listing, from its county, address and point (see the class comment). */
    Outcome decide(ListingToMatch listing, Context context) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        Optional<CountyRef> found = context.counties.computeIfAbsent(listing.countyFips(), repository::countyByFips);
        if (found.isEmpty()) {
            evidence.put("countyFips", listing.countyFips());
            return Outcome.unresolved(ListingMatchReason.COUNTY_NOT_FOUND, List.of(), evidence);
        }
        CountyRef county = found.get();
        evidence.put("county", county.fipsCode() + " " + county.name() + " (" + county.type() + ")");
        boolean region = REGION.equals(county.type());

        Integer houseNumber = ListingAddressNormalizer.houseNumber(listing.streetNumber());
        String streetName = ListingAddressNormalizer.streetName(listing.streetName());
        boolean hasAddress = houseNumber != null && streetName != null;
        boolean hasPoint = listing.latitude() != null && listing.longitude() != null;
        if (!hasAddress && !hasPoint) {
            return Outcome.unresolved(region ? ListingMatchReason.TOWN_EVIDENCE_MISSING
                    : ListingMatchReason.LISTING_LOCATION_MISSING, List.of(), evidence);
        }

        List<AddressCandidate> sameNumber = hasAddress ? repository.addressCandidates(county.id(), houseNumber,
                ListingAddressNormalizer.zip5(listing.zipCode())) : List.of();
        List<ParcelOwner> owners = hasPoint ? repository.parcelOwners(listing.latitude(), listing.longitude())
                : List.of();
        List<String> overLimit = new ArrayList<>();
        if (sameNumber.size() > ListingMatchJdbcRepository.MAX_CANDIDATES) {
            overLimit.add("address");
        }
        if (owners.size() > ListingMatchJdbcRepository.MAX_CANDIDATES) {
            overLimit.add("parcel");
        }
        if (!overLimit.isEmpty()) {
            evidence.put("tooManyCandidates", overLimit);
            evidence.put("candidateLimit", ListingMatchJdbcRepository.MAX_CANDIDATES);
            return Outcome.ambiguous(ListingMatchReason.TOO_MANY_CANDIDATES, List.of(), evidence);
        }

        List<AddressCandidate> address = sameStreetAndUnit(listing, sameNumber);
        List<ParcelOwner> parcels = new ArrayList<>();
        List<Long> parcelsOtherCounty = new ArrayList<>();
        if (hasPoint) {
            for (ParcelOwner owner : owners) {
                if (Objects.equals(owner.countyId(), county.id())) {
                    parcels.add(owner);
                } else {
                    parcelsOtherCounty.add(owner.propertyId());
                }
            }
        }
        evidence.put("addressCandidates", address.stream().map(AddressCandidate::propertyId).distinct().toList());
        evidence.put("parcelCandidates", parcels.stream().map(ParcelOwner::propertyId).distinct().toList());
        if (!parcelsOtherCounty.isEmpty()) {
            evidence.put("parcelCandidatesOtherCounty", parcelsOtherCounty);
        }

        boolean townScoped = region || address.stream().anyMatch(a -> a.subdivisionId() != null)
                || parcels.stream().anyMatch(p -> p.subdivisionId() != null);
        boolean hasUnit = ListingAddressNormalizer.unit(listing.unit()) != null;
        if (!townScoped) {
            return byAddressAndParcel(address, parcels, null, hasUnit, evidence);
        }
        return byTown(listing, county, address, parcels, hasUnit, evidence, context);
    }

    /**
     * Town-scoped county: the town is resolved from the candidates' assessing towns and checked against the region
     * before any link; then the address and parcel decide within that one town.
     */
    private Outcome byTown(ListingToMatch listing, CountyRef county, List<AddressCandidate> address,
                           List<ParcelOwner> parcels, boolean hasUnit, Map<String, Object> evidence,
                           Context context) {
        Map<Long, SubdivisionRef> ofRegion = context.subdivisions.computeIfAbsent(county.id(), id -> {
            Map<Long, SubdivisionRef> byId = new HashMap<>();
            repository.subdivisionsOfCounty(id).forEach(s -> byId.put(s.id(), s));
            return byId;
        });
        if (ofRegion.values().stream().noneMatch(s -> s.parentSubdivisionId() == null)) {
            return Outcome.unresolved(ListingMatchReason.TOWN_REFERENCE_MISSING, List.of(), evidence);
        }
        String cityHint = cityHint(listing.city(), ofRegion);
        if (cityHint != null) {
            evidence.put("cityHint", cityHint + " (recorded only; a city name never selects the town)");
        }

        Map<Long, Long> townOf = new LinkedHashMap<>();
        address.forEach(a -> townOf.put(a.propertyId(), a.subdivisionId()));
        parcels.forEach(p -> townOf.put(p.propertyId(), p.subdivisionId()));
        if (townOf.isEmpty()) {
            return byAddressAndParcel(address, parcels, null, hasUnit, evidence);
        }
        List<Long> candidates = cap(townOf.keySet());
        if (townOf.containsValue(null)) {
            return Outcome.unresolved(ListingMatchReason.PROPERTY_TOWN_MISSING, candidates, evidence);
        }
        Set<Long> townIds = new LinkedHashSet<>(townOf.values());
        Map<Long, SubdivisionRef> known = new HashMap<>(ofRegion);
        Set<Long> unknown = new HashSet<>(townIds);
        unknown.removeAll(known.keySet());
        known.putAll(repository.subdivisionsById(unknown));
        List<String> towns = new ArrayList<>();
        for (Long townId : townIds) {
            SubdivisionRef town = known.get(townId);
            if (town == null || town.countyId() != county.id()) {
                evidence.put("towns", townIds);
                return Outcome.ambiguous(ListingMatchReason.TOWN_OUTSIDE_REGION, candidates, evidence);
            }
            if (town.parentSubdivisionId() != null) {
                evidence.put("nestedReference", town.geoid() + " " + town.name() + " (" + town.type() + ")");
                return Outcome.unresolved(ListingMatchReason.PROPERTY_TOWN_MISSING, candidates, evidence);
            }
            towns.add(town.geoid() + " " + town.name());
        }
        evidence.put("towns", towns);
        if (townIds.size() > 1) {
            return Outcome.ambiguous(ListingMatchReason.TOWN_CONFLICT, candidates, evidence);
        }
        return byAddressAndParcel(address, parcels, townIds.iterator().next(), hasUnit, evidence);
    }

    /**
     * The link decision from the address candidates and the parcel owners (all of one county, and one town if any). A
     * listing without a unit is never linked to a building whose units are properties of their own: it may be any of
     * them, so it stays SEVERAL_PROPERTIES.
     */
    private Outcome byAddressAndParcel(List<AddressCandidate> address, List<ParcelOwner> parcels, Long townId,
                                       boolean hasUnit, Map<String, Object> evidence) {
        Set<Long> parcelIds = new LinkedHashSet<>();
        parcels.forEach(p -> parcelIds.add(p.propertyId()));
        Map<Long, AddressCandidate> byProperty = new LinkedHashMap<>();
        address.forEach(a -> byProperty.putIfAbsent(a.propertyId(), a));

        if (byProperty.size() == 1) {
            AddressCandidate only = byProperty.values().iterator().next();
            if (parcelIds.isEmpty() || confirmedBy(only, parcelIds)) {
                if (!hasUnit && only.hasUnits()) {
                    evidence.put("buildingWithUnits", only.propertyId());
                    return Outcome.ambiguous(ListingMatchReason.SEVERAL_PROPERTIES, List.of(only.propertyId()),
                            evidence);
                }
                return Outcome.matched(only.propertyId(), townId, parcelIds.isEmpty() ? ListingMatchMethod.ADDRESS
                        : ListingMatchMethod.ADDRESS_AND_PARCEL, evidence);
            }
            Set<Long> both = new LinkedHashSet<>(byProperty.keySet());
            both.addAll(parcelIds);
            return Outcome.ambiguous(ListingMatchReason.EVIDENCE_CONFLICT, cap(both), evidence);
        }
        if (byProperty.size() > 1) {
            List<AddressCandidate> confirmed = byProperty.values().stream().filter(a -> confirmedBy(a, parcelIds))
                    .toList();
            if (!parcelIds.isEmpty() && confirmed.size() == 1 && (hasUnit || !confirmed.get(0).hasUnits())) {
                return Outcome.matched(confirmed.get(0).propertyId(), townId, ListingMatchMethod.ADDRESS_AND_PARCEL,
                        evidence);
            }
            return Outcome.ambiguous(ListingMatchReason.SEVERAL_PROPERTIES, cap(byProperty.keySet()), evidence);
        }
        if (!parcelIds.isEmpty()) {
            return Outcome.ambiguous(ListingMatchReason.PARCEL_ONLY, cap(parcelIds), evidence);
        }
        return new Outcome(ListingMatchStatus.UNMATCHED, ListingMatchReason.NO_PROPERTY, null, null, null, List.of(),
                evidence);
    }

    /** The parcel confirms a candidate when it belongs to the candidate or to its building (a condominium unit). */
    private static boolean confirmedBy(AddressCandidate candidate, Set<Long> parcelIds) {
        return parcelIds.contains(candidate.propertyId())
                || (candidate.parentPropertyId() != null && parcelIds.contains(candidate.parentPropertyId()));
    }

    /**
     * The candidates with the listing's street and unit. Street name equal after normalization, the street type and
     * direction equal when both sides have one (or the name and type written together equal). With a unit: the same
     * unit. Without a unit: the candidates without a unit, or all of them when every one has a unit (a building
     * without a unit number stays several).
     */
    static List<AddressCandidate> sameStreetAndUnit(ListingToMatch listing, List<AddressCandidate> candidates) {
        String name = ListingAddressNormalizer.streetName(listing.streetName());
        String suffix = ListingAddressNormalizer.suffix(listing.streetSuffix());
        String direction = ListingAddressNormalizer.direction(listing.streetDirection());
        String unit = ListingAddressNormalizer.unit(listing.unit());
        List<AddressCandidate> sameStreet = candidates.stream().filter(c -> {
            String cName = ListingAddressNormalizer.streetName(c.streetName());
            String cSuffix = ListingAddressNormalizer.suffix(c.streetSuffix());
            if (cName == null) {
                return false;
            }
            boolean names = name.equals(cName) && (suffix == null || cSuffix == null || suffix.equals(cSuffix))
                    || join(name, suffix).equals(join(cName, cSuffix));
            String before = ListingAddressNormalizer.direction(c.streetPrefix());
            String after = ListingAddressNormalizer.direction(c.streetSuffixDirection());
            boolean directions = direction == null || (before == null && after == null)
                    || direction.equals(before) || direction.equals(after);
            return names && directions;
        }).toList();
        if (unit != null) {
            return sameStreet.stream().filter(c -> unit.equals(ListingAddressNormalizer.unit(c.unit()))).toList();
        }
        List<AddressCandidate> withoutUnit = sameStreet.stream()
                .filter(c -> ListingAddressNormalizer.unit(c.unit()) == null).toList();
        return withoutUnit.isEmpty() ? sameStreet : withoutUnit;
    }

    /**
     * The town or borough/city of the region whose name is the listing's city, for the record: a borough gives its
     * parent town. Postal city names often differ from the assessing town, so this never decides anything.
     */
    private static String cityHint(String city, Map<Long, SubdivisionRef> ofRegion) {
        String wanted = ListingAddressNormalizer.text(city);
        if (wanted == null) {
            return null;
        }
        for (SubdivisionRef s : ofRegion.values()) {
            if (wanted.equals(ListingAddressNormalizer.text(s.name()))) {
                SubdivisionRef parent = s.parentSubdivisionId() == null ? null : ofRegion.get(s.parentSubdivisionId());
                return parent == null ? s.geoid() + " " + s.name()
                        : s.name() + " " + s.type().toLowerCase(Locale.ROOT) + ", in " + parent.geoid() + " "
                        + parent.name();
            }
        }
        return null;
    }

    // ------------------------------------------------------------------------------------------------ review, report

    /** {@inheritDoc} */
    @Override
    public ListingMatchPageDTO findMatches(String status, String reason, String sourceCode, String countyFips,
                                           Long propertyId, Integer page, Integer size) {
        String statusName = enumName(status, ListingMatchStatus.class, "status");
        String reasonName = enumName(reason, ListingMatchReason.class, "reason");
        String source = sourceCode(sourceCode);
        String fips = countyFips(countyFips);
        if (propertyId != null && propertyId < 1) {
            throw new IllegalArgumentException("propertyId must be a positive id");
        }
        int pageNumber = page == null ? 0 : page;
        int pageSize = size == null ? DEFAULT_PAGE_SIZE : size;
        if (pageNumber < 0) {
            throw new IllegalArgumentException("page must be 0 or more");
        }
        if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        requireMigrations();
        ListingMatchJdbcRepository.MatchFilter filter =
                new ListingMatchJdbcRepository.MatchFilter(statusName, reasonName, source, fips, propertyId);
        long total = repository.countMatches(filter);
        List<ListingMatchDTO> content = total == 0 ? List.of()
                : repository.findMatches(filter, pageSize, (long) pageNumber * pageSize).stream()
                .map(this::toDto).toList();
        return new ListingMatchPageDTO(content, pageNumber, pageSize, total,
                (int) ((total + pageSize - 1) / pageSize));
    }

    /** {@inheritDoc} */
    @Override
    public ListingMatchCoverageDTO coverage(String sourceCode, String countyFips) {
        String source = sourceCode(sourceCode);
        String fips = countyFips(countyFips);
        requireMigrations();
        List<ListingMatchCoverageDTO.CountyCoverage> byCounty = new ArrayList<>();
        long listings = 0;
        long matched = 0;
        long conflict = 0;
        long ambiguous = 0;
        long unmatched = 0;
        long unresolved = 0;
        long notChecked = 0;
        for (ListingMatchJdbcRepository.CountyCounts c : repository.countsByCounty(source, fips)) {
            byCounty.add(new ListingMatchCoverageDTO.CountyCoverage(c.countyFips(), c.countyName(), c.countyType(),
                    c.listings(), c.matched(), c.conflict(), c.ambiguous(), c.unmatched(), c.unresolved(),
                    c.notChecked(), percent(c.matched(), c.listings())));
            listings += c.listings();
            matched += c.matched();
            conflict += c.conflict();
            ambiguous += c.ambiguous();
            unmatched += c.unmatched();
            unresolved += c.unresolved();
            notChecked += c.notChecked();
        }
        Map<ListingMatchReason.Category, Long> byCategory = new EnumMap<>(ListingMatchReason.Category.class);
        List<ListingMatchCoverageDTO.ReasonCount> byReason = new ArrayList<>();
        for (ListingMatchJdbcRepository.GroupCount g : repository.countsByReason(source, fips)) {
            ListingMatchReason.Category category = category(g.key());
            if (category != null) {
                byCategory.merge(category, g.count(), Long::sum);
            }
            byReason.add(new ListingMatchCoverageDTO.ReasonCount(g.status(), g.key(),
                    category == null ? null : category.name(), g.count()));
        }
        Map<String, Long> byMethod = new LinkedHashMap<>();
        repository.countsByMethod(source, fips).forEach(g -> byMethod.merge(g.key(), g.count(), Long::sum));
        return new ListingMatchCoverageDTO(source, fips, listings, matched, conflict, ambiguous, unmatched,
                unresolved, notChecked, percent(matched, listings),
                byCategory.entrySet().stream().map(e -> new ListingMatchCoverageDTO.CategoryCount(e.getKey().name(),
                        e.getValue())).toList(),
                byReason,
                byMethod.entrySet().stream().map(e -> new ListingMatchCoverageDTO.MethodCount(e.getKey(),
                        e.getValue())).toList(),
                byCounty);
    }

    private ListingMatchDTO toDto(ListingMatchJdbcRepository.MatchView v) {
        JsonNode evidence;
        try {
            evidence = v.evidenceJson() == null ? null : objectMapper.readTree(v.evidenceJson());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored matching evidence is not JSON", e);
        }
        ListingMatchReason.Category reasonCategory = category(v.reason());
        String category = reasonCategory == null ? null : reasonCategory.name();
        return new ListingMatchDTO(v.listingId(), v.sourceCode(), v.sourcePropertyId(), v.sourceListingId(),
                v.listingStatus(), v.addressLine(), v.unit(), v.city(), v.zipCode(), v.countyFips(), v.countyName(),
                v.status(), v.reason(), category, v.propertyId(), v.propertyFolio(), v.townGeoid(), v.townName(),
                v.method(), v.candidatePropertyIds(), evidence, v.matchedAt(), v.checkedAt());
    }

    // ------------------------------------------------------------------------------------------------ helpers

    /** The source's code as stored; null when none is given; 404 when unknown. */
    private String sourceCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return sources.findByCodeIgnoreCase(code.trim())
                .orElseThrow(() -> new ListingSourceNotFoundException(code.trim().toUpperCase(Locale.ROOT)))
                .getCode();
    }

    /** A 5-digit FIPS code; null when none is given; 400 otherwise. */
    private static String countyFips(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String fips = value.trim();
        if (!fips.matches("[0-9]{5}")) {
            throw new IllegalArgumentException("countyFips must be 5 digits, for example 12086 or 09110");
        }
        return fips;
    }

    /** The constant name of an enum value in any letter case; null when none is given; 400 with the allowed values. */
    private static <E extends Enum<E>> String enumName(String value, Class<E> type, String parameter) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(parameter + " must be one of "
                    + java.util.Arrays.toString(type.getEnumConstants()));
        }
    }

    /**
     * The coverage group of a stored reason; null when there is none, or for a reason this version does not know (a
     * stored row is data: it must not turn a read into a 400).
     */
    static ListingMatchReason.Category category(String reason) {
        if (reason == null) {
            return null;
        }
        try {
            return ListingMatchReason.valueOf(reason).category();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** part / whole in percent with one decimal; null when whole is 0. */
    private static BigDecimal percent(long part, long whole) {
        return whole == 0 ? null : BigDecimal.valueOf(part * 100.0 / whole).setScale(1, RoundingMode.HALF_UP);
    }

    /** 409 with the missing migration when V66, V68, V69 or V70 has not been applied to this database. */
    private void requireMigrations() {
        String missing = !scopes.hasTable("listings") ? "V66 (listings)"
                : !scopes.hasTable("county_subdivisions") ? "V68 (county_subdivisions)"
                : !repository.hasColumn("properties", "subdivision_id") ? "V69 (properties.subdivision_id)"
                : !scopes.hasTable(MATCHES_TABLE) ? "V70 (" + MATCHES_TABLE + ")" : null;
        if (missing != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Apply migration " + missing + " first");
        }
    }

    private static String join(String name, String suffix) {
        return suffix == null ? name : name + " " + suffix;
    }

    /** Sorted, at most {@link #MAX_STORED_CANDIDATES}. */
    private static List<Long> cap(Set<Long> ids) {
        return new TreeSet<>(ids).stream().limit(MAX_STORED_CANDIDATES).toList();
    }

    private String json(Map<String, Object> evidence) {
        try {
            return objectMapper.writeValueAsString(evidence);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot write the matching evidence", e);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /** Which checked listings a run selects again: the MATCHED ones, the ones not MATCHED. */
    private record Recheck(boolean matched, boolean unmatched) {
    }

    /** What a run reads once: counties by FIPS and the subdivisions of each town-scoped county. */
    static final class Context {
        final Map<String, Optional<CountyRef>> counties = new HashMap<>();
        final Map<Long, Map<Long, SubdivisionRef>> subdivisions = new HashMap<>();
    }

    /** The decision for one listing, before it is merged with a stored link. */
    record Outcome(ListingMatchStatus status, ListingMatchReason reason, Long propertyId, Long subdivisionId,
                   ListingMatchMethod method, List<Long> candidates, Map<String, Object> evidence) {

        static Outcome matched(long propertyId, Long subdivisionId, ListingMatchMethod method,
                               Map<String, Object> evidence) {
            return new Outcome(ListingMatchStatus.MATCHED, null, propertyId, subdivisionId, method,
                    List.of(propertyId), evidence);
        }

        static Outcome ambiguous(ListingMatchReason reason, List<Long> candidates, Map<String, Object> evidence) {
            return new Outcome(ListingMatchStatus.AMBIGUOUS, reason, null, null, null, candidates, evidence);
        }

        static Outcome unresolved(ListingMatchReason reason, List<Long> candidates, Map<String, Object> evidence) {
            return new Outcome(ListingMatchStatus.UNRESOLVED, reason, null, null, null, candidates, evidence);
        }
    }
}
