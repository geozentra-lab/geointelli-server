package com.geointelli.ai.property.service.service.impl;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.RealtorServiceZipDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsDTO;
import com.geointelli.ai.property.service.dto.RealtorServiceZipsRequest;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionDTO;
import com.geointelli.ai.property.service.dto.ServiceZipSuggestionsDTO;
import com.geointelli.ai.property.service.dto.SkippedServiceZipDTO;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.CountyRow;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.CountyZipRow;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.SuggestionRow;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.RealtorServiceZipService;

import lombok.RequiredArgsConstructor;

/**
 * Default {@link RealtorServiceZipService}: validates the whole new list before writing anything, then replaces the
 * stored rows in one transaction. Only the ZIPs and counties being added are checked against the licenses; stored
 * ZIPs may stay whatever their state's license. Licenses are valid on today's UTC date, like the realtor directory.
 * Suggestions (SCRUM-253) are read only: the candidates come from the repository in order, this class keeps the
 * licensed, not yet stored ZIPs, once each, up to the limit.
 */
@Service
@RequiredArgsConstructor
public class RealtorServiceZipServiceImpl implements RealtorServiceZipService {

    static final String NO_LICENSE = "A verified, unexpired realtor license is required before choosing service ZIPs";
    /** Follows the ZIP: no ZIP area has these digits, for example a PO-box-only ZIP or a state not loaded yet. */
    static final String UNKNOWN_ZIP = ": unknown ZIP, or its state's ZIP areas are not loaded yet";
    /** Follows the county: the county is known but no ZIP area of it is loaded. */
    static final String NO_COUNTY_ZIPS = "no ZIP areas loaded for this county yet";

    private final JdbcRealtorServiceZipRepository zips;
    private final CurrentUserService currentUser;

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public RealtorServiceZipsDTO getMine() {
        long userId = currentUser.getCurrentUserEntity().getId();
        return answer(userId, today(), List.of());
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public RealtorServiceZipsDTO replaceMine(RealtorServiceZipsRequest request) {
        long userId = currentUser.getCurrentUserEntity().getId();
        LocalDate today = today();
        // Replacements of one realtor's list run one after the other: the checks below read the stored list, and the
        // ZIP limit must hold for the list that ends up stored.
        zips.lockOwner(userId);
        Set<String> stored = zips.storedZips(userId);

        Set<String> typed = new LinkedHashSet<>(request.zipsOrEmpty());
        Set<String> added = new LinkedHashSet<>(typed);
        added.removeAll(stored);
        Set<Long> countyIds = new LinkedHashSet<>(request.countiesOrEmpty());

        // Only additions need a license: a list that keeps or removes stored ZIPs is accepted without one.
        Set<String> licensed = zips.licensedStates(userId, today);
        if (licensed.isEmpty() && (!added.isEmpty() || !countyIds.isEmpty()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, NO_LICENSE);

        List<String> problems = new ArrayList<>();
        Set<String> wanted = new TreeSet<>();

        // A stored ZIP is kept whatever the license of its state; it just does not count while the license is missing.
        for (String zip : typed) {
            if (stored.contains(zip)) wanted.add(zip);
        }
        Map<String, String> addedStates = zips.statesOfZips(added);
        for (String zip : added) {
            String state = addedStates.get(zip);
            if (state == null) problems.add(zip + UNKNOWN_ZIP);
            else if (!licensed.contains(state)) problems.add(zip + ": in " + state + noLicense());
            else wanted.add(zip);
        }

        Map<Long, CountyRow> counties = zips.counties(countyIds);
        List<Long> usable = new ArrayList<>();
        for (Long id : countyIds) {
            CountyRow county = counties.get(id);
            if (county == null) problems.add("county " + id + ": not found");
            else if (!licensed.contains(county.stateCode()))
                problems.add("county " + id + " (" + county.name() + "): in " + county.stateCode() + noLicense());
            else if (county.fipsCode() == null)
                problems.add("county " + id + " (" + county.name() + "): has no FIPS code, so its ZIPs are unknown");
            else usable.add(id);
        }
        List<CountyZipRow> countyZips = zips.zipsOfCounties(usable);
        Set<Long> countiesWithZips = new HashSet<>();
        for (CountyZipRow row : countyZips) countiesWithZips.add(row.countyId());
        for (Long id : usable) {
            if (!countiesWithZips.contains(id))
                problems.add("county " + id + " (" + counties.get(id).name() + "): " + NO_COUNTY_ZIPS);
        }
        if (!problems.isEmpty()) throw new IllegalArgumentException("Invalid service area: " + String.join("; ", problems));

        Map<String, SkippedServiceZipDTO> skipped = new LinkedHashMap<>();
        for (CountyZipRow row : countyZips) {
            if (stored.contains(row.zcta()) || licensed.contains(row.stateCode())) wanted.add(row.zcta());
            else skipped.putIfAbsent(row.zcta(), new SkippedServiceZipDTO(row.zcta(), row.stateCode(),
                    row.countyId(), counties.get(row.countyId()).name()));
        }
        if (wanted.size() > MAX_ZIPS) throw new IllegalArgumentException("At most " + MAX_ZIPS
                + " service ZIPs are allowed; this list has " + wanted.size() + " after the counties were expanded");

        zips.replace(userId, wanted);
        List<SkippedServiceZipDTO> skippedList = new ArrayList<>(skipped.values());
        skippedList.sort((a, b) -> a.zip().compareTo(b.zip()));
        return answer(userId, today, skippedList);
    }

    /** {@inheritDoc} */
    @Override
    @Transactional(readOnly = true)
    public ServiceZipSuggestionsDTO suggestMine() {
        long userId = currentUser.getCurrentUserEntity().getId();
        Set<String> licensed = zips.licensedStates(userId, today());
        if (licensed.isEmpty()) return new ServiceZipSuggestionsDTO(List.of(), 0, MAX_SUGGESTIONS);
        Set<String> stored = zips.storedZips(userId);

        // The candidates come in suggestion order; the first source of a ZIP wins.
        Map<String, ServiceZipSuggestionDTO> suggestions = new LinkedHashMap<>();
        for (SuggestionRow row : zips.suggestionCandidates(userId)) {
            if (suggestions.size() == MAX_SUGGESTIONS) break;
            if (!licensed.contains(row.stateCode()) || stored.contains(row.zcta())) continue;
            suggestions.putIfAbsent(row.zcta(), new ServiceZipSuggestionDTO(row.zcta(), row.stateCode(),
                    row.countyNames(), row.source(), row.sourceId(), reason(row)));
        }
        List<ServiceZipSuggestionDTO> list = new ArrayList<>(suggestions.values());
        return new ServiceZipSuggestionsDTO(list, list.size(), MAX_SUGGESTIONS);
    }

    /** The text shown next to a suggestion: "Deal: title", "Target county: name" or "Lead: title". */
    private static String reason(SuggestionRow row) {
        return switch (row.source()) {
            case DEAL -> "Deal: " + row.label();
            case TARGET_COUNTY -> "Target county: " + row.label();
            case LEAD -> "Lead: " + row.label();
        };
    }

    private RealtorServiceZipsDTO answer(long userId, LocalDate today, List<SkippedServiceZipDTO> skipped) {
        List<RealtorServiceZipDTO> stored = zips.findForUser(userId, today).stream()
                .map(r -> new RealtorServiceZipDTO(r.zcta(), r.stateCode(), r.countyNames(), r.active(), r.createdAt()))
                .toList();
        return new RealtorServiceZipsDTO(stored, stored.size(), MAX_ZIPS, skipped);
    }

    private static String noLicense() { return ", where you hold no verified, unexpired license"; }

    private static LocalDate today() { return LocalDate.now(ZoneOffset.UTC); }
}
