package com.geointelli.ai.property.service.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.dto.ListingDTO;
import com.geointelli.ai.property.service.dto.ListingImportRequest;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO.ReasonCount;
import com.geointelli.ai.property.service.dto.ListingImportResultDTO.Rejection;
import com.geointelli.ai.property.service.dto.ListingRecord;
import com.geointelli.ai.property.service.entity.ListingAuthorizationStatus;
import com.geointelli.ai.property.service.entity.ListingRejectionReason;
import com.geointelli.ai.property.service.entity.ListingSource;
import com.geointelli.ai.property.service.exception.InvalidListingRecordException;
import com.geointelli.ai.property.service.exception.ListingSourceNotFoundException;
import com.geointelli.ai.property.service.repository.ListingJdbcRepository;
import com.geointelli.ai.property.service.repository.ListingJdbcRepository.Key;
import com.geointelli.ai.property.service.repository.ListingJdbcRepository.Stored;
import com.geointelli.ai.property.service.repository.ListingJdbcRepository.Write;
import com.geointelli.ai.property.service.repository.ListingSourceRepository;
import com.geointelli.ai.property.service.service.ListingImportService;
import com.geointelli.ai.property.service.service.ListingNormalizationService;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Checks the request and the source, normalizes every record, decides for each one whether it is new, changed,
 * unchanged or older than what is stored, then writes the listings and the import row in ONE transaction: an import
 * is stored completely or not at all. One import per source runs at a time in this service instance.
 */
@Slf4j
@Service
public class ListingImportServiceImpl implements ListingImportService {

    static final String TABLE = "listings";
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_FILE_NAME = 200;

    private final ListingSourceRepository sources;
    private final ListingJdbcRepository listings;
    private final ListingNormalizationService normalization;
    private final ReferenceDataScopeService scopes;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transaction;
    private final Clock clock = Clock.systemUTC();
    /** Sources with an import running now. */
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    public ListingImportServiceImpl(ListingSourceRepository sources, ListingJdbcRepository listings,
                                    ListingNormalizationService normalization, ReferenceDataScopeService scopes,
                                    ObjectMapper objectMapper, PlatformTransactionManager transactionManager) {
        this.sources = sources;
        this.listings = listings;
        this.normalization = normalization;
        this.scopes = scopes;
        this.objectMapper = objectMapper;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** {@inheritDoc} */
    @Override
    public ListingImportResultDTO importListings(ListingImportRequest request, String importedBy) {
        // 1. The request
        if (request == null) {
            throw new IllegalArgumentException("A request body is required");
        }
        // Microseconds: what PostgreSQL keeps
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (request.collectedAt() == null) {
            throw new IllegalArgumentException("collectedAt is required, for example 2026-11-20T08:00:00Z");
        }
        if (request.collectedAt().isAfter(now)) {
            throw new IllegalArgumentException("collectedAt must not be in the future");
        }
        if (request.records() == null) {
            throw new IllegalArgumentException("records is required; send [] for a file without records");
        }
        if (request.records().size() > MAX_RECORDS) {
            throw new IllegalArgumentException("At most " + MAX_RECORDS + " records per import; split the file");
        }
        String fileName = request.fileName() == null || request.fileName().isBlank() ? null
                : request.fileName().trim();
        if (fileName != null && fileName.length() > MAX_FILE_NAME) {
            throw new IllegalArgumentException("fileName must not be longer than " + MAX_FILE_NAME + " characters");
        }

        // 2. The source: known, and authorized by the product owner
        ListingSource source = source(request.sourceCode());
        if (source.getAuthorizationStatus() != ListingAuthorizationStatus.AUTHORIZED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The listing source " + source.getCode()
                    + " is " + source.getAuthorizationStatus() + ": only an AUTHORIZED source may feed the listings"
                    + " table");
        }
        requireTable();

        String code = source.getCode();
        if (!running.add(code)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "An import from " + code + " is already running; try again when it ends");
        }
        try {
            return importRecords(code, fileName, request.collectedAt(), request.records(), importedBy, now);
        } finally {
            running.remove(code);
        }
    }

    /** {@inheritDoc} */
    @Override
    public List<ListingDTO> find(String sourceCode, String sourcePropertyId, String zipCode, Integer limit) {
        String propertyId = sourcePropertyId == null || sourcePropertyId.isBlank() ? null : sourcePropertyId.trim();
        String zip = zipCode == null || zipCode.isBlank() ? null : zipCode.trim();
        if (propertyId == null && zip == null) {
            throw new IllegalArgumentException("Give sourcePropertyId or zipCode");
        }
        if (zip != null && !zip.matches("\\d{5}")) {
            throw new IllegalArgumentException("zipCode must be 5 digits");
        }
        int rows = limit == null ? DEFAULT_LIMIT : limit;
        if (rows < 1 || rows > MAX_LISTINGS) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LISTINGS);
        }
        ListingSource source = source(sourceCode);
        requireTable();
        return listings.find(source.getCode(), propertyId, zip, rows);
    }

    /** Normalizes, sorts and writes the records; the counts are known before anything is written. */
    private ListingImportResultDTO importRecords(String code, String fileName, Instant collectedAt,
                                                 List<JsonNode> records, String importedBy, Instant now) {
        Set<String> counties = listings.findCountyFips();
        Map<ListingRejectionReason, Integer> reasons = new EnumMap<>(ListingRejectionReason.class);
        for (ListingRejectionReason reason : ListingRejectionReason.values()) {
            reasons.put(reason, 0);
        }
        List<Rejection> rejections = new ArrayList<>();

        // Normalize; the first record of an identity wins, a repeat in the same file is rejected
        Map<Key, ListingRecord> valid = new LinkedHashMap<>();
        for (int index = 0; index < records.size(); index++) {
            JsonNode raw = records.get(index);
            try {
                ListingRecord listing = normalization.normalize(raw, counties);
                Key key = new Key(listing.sourcePropertyId(), listing.sourceListingId());
                if (valid.putIfAbsent(key, listing) != null) {
                    throw new InvalidListingRecordException(ListingRejectionReason.DUPLICATE_IN_FILE,
                            "property_id " + key.sourcePropertyId() + " and listing_id " + key.sourceListingId()
                                    + " already appear earlier in the file");
                }
            } catch (InvalidListingRecordException e) {
                reasons.merge(e.getReason(), 1, Integer::sum);
                if (rejections.size() < MAX_REJECTIONS_LISTED) {
                    rejections.add(new Rejection(index, rawText(raw, "property_id"), rawText(raw, "listing_id"),
                            e.getReason().name(), e.getMessage()));
                }
            }
        }

        // Compare with what is stored: new, changed, unchanged, or older at the source than the stored row
        Map<Key, Stored> stored = listings.findStored(code,
                valid.keySet().stream().map(Key::sourcePropertyId).collect(LinkedHashSet::new, Set::add, Set::addAll));
        List<Write> inserts = new ArrayList<>();
        List<Write> updates = new ArrayList<>();
        int unchanged = 0;
        int older = 0;
        for (Map.Entry<Key, ListingRecord> entry : valid.entrySet()) {
            ListingRecord listing = entry.getValue();
            String hash = hash(listing);
            Stored current = stored.get(entry.getKey());
            if (current == null) {
                inserts.add(new Write(null, listing, hash));
            } else if (isOlder(listing.sourceUpdatedAt(), current.sourceUpdatedAt())) {
                older++;
            } else if (hash.equals(current.contentHash())) {
                unchanged++;
            } else {
                updates.add(new Write(current.id(), listing, hash));
            }
        }

        int rejected = records.size() - valid.size();
        List<ReasonCount> counts = reasons.entrySet().stream()
                .map(e -> new ReasonCount(e.getKey().name(), e.getValue())).toList();
        ListingImportResultDTO counted = new ListingImportResultDTO(null, code, fileName, collectedAt, now,
                importedBy, records.size(), inserts.size(), updates.size(), unchanged, older, rejected, counts,
                List.copyOf(rejections), rejected > rejections.size());

        // Write everything, or nothing
        ListingImportResultDTO result = transaction.execute(status -> {
            long importId = listings.insertImport(counted, json(reasons));
            listings.insert(code, inserts, collectedAt, importId, now);
            listings.update(code, updates, collectedAt, importId, now);
            return new ListingImportResultDTO(importId, counted.sourceCode(), counted.fileName(),
                    counted.collectedAt(), counted.importedAt(), counted.importedBy(), counted.read(),
                    counted.created(), counted.updated(), counted.unchanged(), counted.older(), counted.rejected(),
                    counted.rejectionCounts(), counted.rejections(), counted.rejectionsTruncated());
        });
        log.info("Listings {} file {}: {} read, {} created, {} updated, {} unchanged, {} older, {} rejected", code,
                fileName, result.read(), result.created(), result.updated(), result.unchanged(), result.older(),
                result.rejected());
        return result;
    }

    /** The source by code, in any letter case; 400 when missing, 404 when unknown. */
    private ListingSource source(String code) {
        if (code == null || code.isBlank()) {
            throw new IllegalArgumentException("sourceCode is required, for example REALTOR_COM");
        }
        return sources.findByCodeIgnoreCase(code.trim())
                .orElseThrow(() -> new ListingSourceNotFoundException(code.trim().toUpperCase(Locale.ROOT)));
    }

    /** 409 when migration V63 has not been applied to this database. */
    private void requireTable() {
        if (!scopes.hasTable(TABLE)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The table " + TABLE + " is missing: apply migration V63 first");
        }
    }

    /** True when both dates are known and the incoming record was updated at the source before the stored one. */
    private static boolean isOlder(Instant incoming, Instant stored) {
        return incoming != null && stored != null && incoming.isBefore(stored);
    }

    /** SHA-256 of every normalized value: the same values always give the same hash. */
    private static String hash(ListingRecord listing) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(listing.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /** The rejection counts as a JSON object, for listing_imports.rejection_counts. */
    private String json(Map<ListingRejectionReason, Integer> reasons) {
        try {
            return objectMapper.writeValueAsString(reasons);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Rejection counts cannot be written as JSON", e);
        }
    }

    /** A top-level value of a raw record as text, for the rejection list; null when absent. */
    private static String rawText(JsonNode raw, String field) {
        if (raw == null || !raw.isObject()) {
            return null;
        }
        JsonNode value = raw.path(field);
        return value.isValueNode() && !value.isNull() ? value.asText() : null;
    }
}
