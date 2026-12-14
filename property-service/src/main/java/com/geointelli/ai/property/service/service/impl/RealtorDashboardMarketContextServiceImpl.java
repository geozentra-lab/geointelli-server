package com.geointelli.ai.property.service.service.impl;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.ComparableCandidateRequest;
import com.geointelli.ai.property.service.dto.ComparableResponse;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO.SectionDTO;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.ComparablesContext;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.MarketContext;
import com.geointelli.ai.property.service.dto.RealtorMarketContextCardDTO.PropertyContext;
import com.geointelli.ai.property.service.repository.CrmTransactionRepository;
import com.geointelli.ai.property.service.repository.CrmTransactionRepository.ActivePropertyRow;
import com.geointelli.ai.property.service.service.ComparableService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.MarketSummaryService;
import com.geointelli.ai.property.service.service.RealtorDashboardMarketContextService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Finds the properties of the current user's open deals and leads, then reads their market and comparable sales from
 * the existing services. Not transactional: each service uses its own transaction, so a comparable search that fails
 * does not cancel the rest of the card.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RealtorDashboardMarketContextServiceImpl implements RealtorDashboardMarketContextService {
    static final String NO_ACTIVE_PROPERTY = "No open deal or lead with a property";
    static final String NOTE = "Each market keeps its own period (periodFrom, periodTo); comparable sales are searched "
        + "over another one (saleDateFrom, saleDateTo). Compare dates before comparing figures: the card combines "
        + "neither periods nor counties.";

    private final CurrentUserService currentUserService;
    private final CrmTransactionRepository transactionRepository;
    private final MarketSummaryService marketSummaryService;
    private final ComparableService comparableService;

    /** {@inheritDoc} */
    @Override
    public RealtorMarketContextCardDTO getMarketContextCard(Long propertyId, int limit) {
        if (propertyId != null && propertyId < 1) {
            throw new IllegalArgumentException("propertyId must be positive, got " + propertyId);
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT + ", got " + limit);
        }
        Long userId = currentUserService.getCurrentUserEntity().getId();
        List<ActivePropertyRow> active = transactionRepository.findActiveProperties(userId);
        List<ActivePropertyRow> shown = active.stream()
            .filter(row -> propertyId == null || propertyId.equals(row.getPropertyId()))
            .limit(limit).toList();
        if (propertyId != null && shown.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Property not found in your open deals and leads");
        }

        // One market per county, read once even when several properties are in it
        Map<Long, MarketContext> markets = new LinkedHashMap<>();
        List<PropertyContext> properties = new ArrayList<>();
        for (ActivePropertyRow row : shown) {
            MarketContext market = row.getCountyId() == null ? null
                : markets.computeIfAbsent(row.getCountyId(), id -> market(row));
            properties.add(property(row, market));
        }

        RealtorMarketContextCardDTO card = new RealtorMarketContextCardDTO();
        card.setScope(RealtorMarketContextCardDTO.SCOPE_CURRENT_USER);
        card.setGeneratedAt(LocalDateTime.now());
        card.setLimit(limit);
        card.setActivePropertyCount(active.size());
        card.setProperties(properties);
        card.setMarkets(new ArrayList<>(markets.values()));
        card.setNote(NOTE);
        if (properties.isEmpty()) {
            card.setStatus(RealtorMarketContextCardDTO.STATUS_UNAVAILABLE);
            card.setUnavailableReason(RealtorMarketContextCardDTO.REASON_NO_ACTIVE_PROPERTY);
            card.setError(NO_ACTIVE_PROPERTY);
        } else {
            card.setStatus(RealtorMarketContextCardDTO.STATUS_OK);
        }
        return card;
    }

    private PropertyContext property(ActivePropertyRow row, MarketContext market) {
        boolean deal = RealtorMarketContextCardDTO.SOURCE_DEAL.equals(row.getSource());
        return new PropertyContext(row.getPropertyId(), row.getAddress(), row.getCity(), row.getZip(), row.getSource(),
            row.getRecordId(), row.getStage(), (deal ? "/api/transactions/" : "/api/leads/") + row.getRecordId(),
            row.getCountyId(),
            market == null ? RealtorMarketContextCardDTO.REASON_NO_COUNTY : market.unavailableReason(),
            comparables(row.getPropertyId()));
    }

    /** The county's market summary, with its default period and providers. */
    private MarketContext market(ActivePropertyRow row) {
        if (row.getFipsCode() == null) {
            return unavailableMarket(row, null, null, RealtorMarketContextCardDTO.REASON_MARKET_NOT_SUPPORTED);
        }
        String marketId = "COUNTY-" + row.getFipsCode();
        String link = "/api/markets/" + marketId + "/summary";
        MarketSummaryDTO summary = marketSummaryService.getSummary(marketId, null, null, null, null);
        if (MarketSummaryDTO.STATUS_NO_DATA.equals(summary.getStatus())) {
            return unavailableMarket(row, marketId, link, RealtorMarketContextCardDTO.REASON_NO_MARKET_DATA);
        }
        // The period of the sales and listings, or of the inventory and demand when there is none
        LocalDate from = null;
        LocalDate to = null;
        if (summary.getPrices() != null && summary.getPrices().getPeriodFrom() != null) {
            from = summary.getPrices().getPeriodFrom();
            to = summary.getPrices().getPeriodTo();
        } else if (summary.getInventoryDemand() != null) {
            from = summary.getInventoryDemand().getPeriodFrom();
            to = summary.getInventoryDemand().getPeriodTo();
        }
        LocalDate latest = summary.getSections().stream().map(SectionDTO::getLatestDataDate)
            .filter(Objects::nonNull).max(LocalDate::compareTo).orElse(null);
        return new MarketContext(row.getCountyId(), row.getCountyName(), row.getStateCode(), marketId,
            RealtorMarketContextCardDTO.STATUS_OK, null, from, to, latest, link, summary);
    }

    private static MarketContext unavailableMarket(ActivePropertyRow row, String marketId, String link,
            String reason) {
        return new MarketContext(row.getCountyId(), row.getCountyName(), row.getStateCode(), marketId,
            RealtorMarketContextCardDTO.STATUS_UNAVAILABLE, reason, null, null, null, link, null);
    }

    /** Same search as the link without parameters; a search that fails or times out leaves the property in the card. */
    private ComparablesContext comparables(Long propertyId) {
        String link = "/api/properties/id/" + propertyId + "/comparables";
        try {
            ComparableResponse found = comparableService.findComparables(propertyId, new ComparableCandidateRequest());
            return new ComparablesContext(found.getStatus(), found.getConsideredCandidates(),
                found.getMinimumCandidates(), found.isCandidatePoolLimitReached(), found.getSaleDateFrom(),
                found.getAsOfDate(), found.getWarnings(), link);
        } catch (DataAccessException | TransactionException failure) {
            log.warn("Comparables unavailable for property {} ({})", propertyId, failure.getClass().getSimpleName());
            return new ComparablesContext(RealtorMarketContextCardDTO.COMPARABLES_UNAVAILABLE, null, null, null, null,
                null, List.of(), link);
        }
    }
}
