package com.geointelli.ai.property.service.service.impl;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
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
import com.geointelli.ai.property.service.dto.SkippedServiceZipDTO;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.CountyRow;
import com.geointelli.ai.property.service.repository.JdbcRealtorServiceZipRepository.CountyZipRow;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.RealtorServiceZipService;

import lombok.RequiredArgsConstructor;

/**
 * Default {@link RealtorServiceZipService}: validates the whole new list before writing anything, then replaces the
 * stored rows in one transaction. Licenses are valid on today's UTC date, like the realtor directory.
 */
@Service
@RequiredArgsConstructor
public class RealtorServiceZipServiceImpl implements RealtorServiceZipService {

    static final String NO_LICENSE = "A verified, unexpired realtor license is required before choosing service ZIPs";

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
        Set<String> licensed = zips.licensedStates(userId, today);
        if (licensed.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, NO_LICENSE);

        List<String> problems = new ArrayList<>();
        Set<String> wanted = new TreeSet<>();

        Set<String> typed = new LinkedHashSet<>(request.zipsOrEmpty());
        Map<String, String> typedStates = zips.statesOfZips(typed);
        for (String zip : typed) {
            String state = typedStates.get(zip);
            if (state == null) problems.add(zip + ": not a Census ZIP area (PO-box-only ZIPs have none)");
            else if (!licensed.contains(state)) problems.add(zip + ": in " + state + noLicense());
            else wanted.add(zip);
        }

        Set<Long> countyIds = new LinkedHashSet<>(request.countiesOrEmpty());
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
        if (!problems.isEmpty()) throw new IllegalArgumentException("Invalid service area: " + String.join("; ", problems));

        Map<String, SkippedServiceZipDTO> skipped = new LinkedHashMap<>();
        for (CountyZipRow row : zips.zipsOfCounties(usable)) {
            if (licensed.contains(row.stateCode())) wanted.add(row.zcta());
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

    private RealtorServiceZipsDTO answer(long userId, LocalDate today, List<SkippedServiceZipDTO> skipped) {
        List<RealtorServiceZipDTO> stored = zips.findForUser(userId, today).stream()
                .map(r -> new RealtorServiceZipDTO(r.zcta(), r.stateCode(), r.countyNames(), r.active(), r.createdAt()))
                .toList();
        return new RealtorServiceZipsDTO(stored, stored.size(), MAX_ZIPS, skipped);
    }

    private static String noLicense() { return ", where you hold no verified, unexpired license"; }

    private static LocalDate today() { return LocalDate.now(ZoneOffset.UTC); }
}
