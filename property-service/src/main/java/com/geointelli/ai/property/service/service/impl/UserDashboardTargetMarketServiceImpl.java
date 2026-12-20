package com.geointelli.ai.property.service.service.impl;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.CountyLocationDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO.SectionDTO;
import com.geointelli.ai.property.service.dto.TargetMarketCardDTO;
import com.geointelli.ai.property.service.repository.CountyRepository;
import com.geointelli.ai.property.service.service.MarketSummaryService;
import com.geointelli.ai.property.service.service.UserDashboardTargetMarketService;
import com.geointelli.ai.property.service.service.UserProfileService;

import lombok.RequiredArgsConstructor;

/**
 * Reads the current user's target counties from their preferences and returns the market summary of one of them.
 * Not transactional: the preferences and the statistic services each use their own transaction.
 */
@Service
@RequiredArgsConstructor
public class UserDashboardTargetMarketServiceImpl implements UserDashboardTargetMarketService {
    static final String NO_TARGET_MARKET = "No target county is saved in your preferences";
    static final String MARKET_NOT_SUPPORTED = "Market data is not supported for this county";
    static final String NO_MARKET_DATA = "No market data exists for this county";

    private final UserProfileService userProfileService;
    private final CountyRepository countyRepository;
    private final MarketSummaryService marketSummaryService;

    /** {@inheritDoc} */
    @Override
    public TargetMarketCardDTO getTargetMarketCard(Long countyId) {
        if (countyId != null && countyId < 1) {
            throw new IllegalArgumentException("countyId must be positive, got " + countyId);
        }
        // Owner comes from the bearer token (401 without one): only the caller's own preferences are read
        List<CountyLocationDTO> targets = userProfileService.getPreferences().getTargetLocations();

        TargetMarketCardDTO card = new TargetMarketCardDTO();
        card.setScope(TargetMarketCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(LocalDateTime.now());
        card.setTargetMarkets(targets);

        if (countyId == null && targets.isEmpty()) {
            return unavailable(card, TargetMarketCardDTO.REASON_NO_TARGET_MARKET, NO_TARGET_MARKET);
        }
        CountyLocationDTO target = countyId == null ? targets.get(0) : targets.stream()
                .filter(saved -> countyId.equals(saved.getCountyId())).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Target market not found"));
        card.setTargetMarket(target);

        Optional<String> fips = countyRepository.findFipsCodeById(target.getCountyId());
        if (fips.isEmpty()) {
            return unavailable(card, TargetMarketCardDTO.REASON_MARKET_NOT_SUPPORTED, MARKET_NOT_SUPPORTED);
        }
        // Default period and providers, as GET /api/markets/COUNTY-{fips}/summary without parameters
        MarketSummaryDTO summary = marketSummaryService.getSummary("COUNTY-" + fips.get(), null, null, null, null);
        if (MarketSummaryDTO.STATUS_NO_DATA.equals(summary.getStatus())) {
            return unavailable(card, TargetMarketCardDTO.REASON_NO_MARKET_DATA, NO_MARKET_DATA);
        }
        card.setStatus(TargetMarketCardDTO.STATUS_OK);
        setPeriod(card, summary);
        card.setLatestDataDate(summary.getSections().stream().map(SectionDTO::getLatestDataDate)
                .filter(Objects::nonNull).max(LocalDate::compareTo).orElse(null));
        card.setSummary(summary);
        return card;
    }

    /** The period of the sales and listings, or of the inventory and demand when there is none. */
    private static void setPeriod(TargetMarketCardDTO card, MarketSummaryDTO summary) {
        if (summary.getPrices() != null && summary.getPrices().getPeriodFrom() != null) {
            card.setPeriodFrom(summary.getPrices().getPeriodFrom());
            card.setPeriodTo(summary.getPrices().getPeriodTo());
        } else if (summary.getInventoryDemand() != null) {
            card.setPeriodFrom(summary.getInventoryDemand().getPeriodFrom());
            card.setPeriodTo(summary.getInventoryDemand().getPeriodTo());
        }
    }

    private static TargetMarketCardDTO unavailable(TargetMarketCardDTO card, String reason, String message) {
        card.setStatus(TargetMarketCardDTO.STATUS_UNAVAILABLE);
        card.setUnavailableReason(reason);
        card.setError(message);
        return card;
    }
}
