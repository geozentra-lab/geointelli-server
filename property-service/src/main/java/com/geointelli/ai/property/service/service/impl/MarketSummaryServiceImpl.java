package com.geointelli.ai.property.service.service.impl;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.BlockDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.RentStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO.SectionDTO;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.service.MarketInventoryDemandService;
import com.geointelli.ai.property.service.service.MarketPriceStatisticsService;
import com.geointelli.ai.property.service.service.MarketSummaryService;
import lombok.RequiredArgsConstructor;

/**
 * Builds the market summary from the two statistic services. It reads their results only: statuses, reasons,
 * sources and dates are copied, never recomputed. Not transactional: each statistic service reads in its own
 * read-only transaction.
 */
@Service
@RequiredArgsConstructor
public class MarketSummaryServiceImpl implements MarketSummaryService {

    /** Level, a hyphen, then the code; the level is checked here, the code by the statistic services. */
    private static final Pattern MARKET_ID = Pattern.compile("^(STATE|COUNTY|ZIP)-(\\S+)$");
    private static final String MARKET_ID_RULE = "marketId must be the level and the code joined by a hyphen: "
            + "STATE-FL, COUNTY-12086 or ZIP-33139";
    private static final String NOTE = "Price section from GET /api/market-statistics/prices (SCRUM-134), inventory "
            + "and demand sections from GET /api/market-statistics/inventory-demand (SCRUM-135), unchanged. Recorded "
            + "sales and listing prices are separate sections and never combined. A section without enough evidence "
            + "is NO_DATA or INSUFFICIENT_DATA with its reason; no figure is replaced by zero.";

    private final MarketPriceStatisticsService priceStatistics;
    private final MarketInventoryDemandService inventoryDemand;

    @Override
    public MarketSummaryDTO getSummary(String marketId, LocalDate from, LocalDate to, String source,
            String rentSource) {
        // invalid market -> 400 before any read; the code, the period and the sources are checked by the services
        if (marketId == null || marketId.isBlank()) throw new IllegalArgumentException("marketId is required");
        Matcher match = MARKET_ID.matcher(marketId.trim().toUpperCase(Locale.ROOT));
        if (!match.matches()) throw new IllegalArgumentException(MARKET_ID_RULE);
        MarketGeographyLevel level = MarketGeographyLevel.valueOf(match.group(1));
        String code = match.group(2);

        MarketPriceStatisticsDTO prices = priceStatistics.getPriceStatistics(level, code, from, to, source,
                rentSource);
        MarketInventoryDemandDTO indicators = inventoryDemand.getInventoryDemand(level, code, from, to, source);

        MarketSummaryDTO summary = new MarketSummaryDTO();
        summary.setMarketId(level + "-" + prices.getGeographyCode());
        summary.setGeographyLevel(level);
        summary.setGeographyCode(prices.getGeographyCode());
        summary.setGeographyName(prices.getGeographyName() != null ? prices.getGeographyName()
                : indicators.getGeographyName());
        summary.setRequestedFrom(from);
        summary.setRequestedTo(to);
        summary.setPrices(prices);
        summary.setInventoryDemand(indicators);
        summary.setGeneratedAt(Instant.now());
        summary.setNote(NOTE);

        List<SectionDTO> sections = summary.getSections();
        sections.add(block(MarketSummaryDTO.SALES, prices.getSales(), prices));
        sections.add(block(MarketSummaryDTO.LISTINGS, prices.getListings(), prices));
        sections.add(rent(MarketSummaryDTO.ASKING_RENTS,
                prices.getRents() == null ? null : prices.getRents().getAsking()));
        sections.add(rent(MarketSummaryDTO.ACHIEVED_RENTS,
                prices.getRents() == null ? null : prices.getRents().getAchieved()));
        sections.add(indicators(MarketSummaryDTO.INVENTORY, indicators.getInventory(), indicators));
        sections.add(indicators(MarketSummaryDTO.DEMAND, indicators.getDemand(), indicators));
        summary.setStatus(status(sections));
        return summary;
    }

    /** Sales or listings: the block's own status, source and dates; coverage is its months against the period. */
    private static SectionDTO block(String name, BlockDTO block, MarketPriceStatisticsDTO prices) {
        SectionDTO section = new SectionDTO();
        section.setSection(name);
        section.setPeriodFrom(prices.getPeriodFrom());
        section.setPeriodTo(prices.getPeriodTo());
        section.setMonthsInPeriod(monthsBetween(prices.getPeriodFrom(), prices.getPeriodTo()));
        if (block == null) return noData(section);
        section.setStatus(block.getStatus());
        section.setStatusReason(block.getStatusReason());
        section.setSource(block.getSource());
        section.setSourceReleaseDate(block.getSourceReleaseDate());
        section.setLatestDataDate(block.getLatestPeriodEnd());
        section.setMonthsWithData(block.getMonths());
        return section;
    }

    /** Asking or achieved rents: one observation, so the coverage is the period it covers. */
    private static SectionDTO rent(String name, RentStatisticsDTO rent) {
        SectionDTO section = new SectionDTO();
        section.setSection(name);
        if (rent == null) return noData(section);
        section.setStatus(rent.getStatus());
        section.setStatusReason(rent.getStatusReason());
        section.setSource(rent.getSource());
        section.setSourceReleaseDate(rent.getSourceReleaseDate());
        section.setLatestDataDate(rent.getPeriodEnd());
        section.setPeriodFrom(rent.getPeriodStart());
        section.setPeriodTo(rent.getPeriodEnd());
        return section;
    }

    /**
     * Inventory or demand: AVAILABLE when every indicator is, PARTIAL when some are, INSUFFICIENT_DATA when none is
     * but some have thin evidence, NO_DATA otherwise. The reason names the indicators without a value.
     */
    private static SectionDTO indicators(String name, List<MarketInventoryDemandDTO.IndicatorDTO> list,
            MarketInventoryDemandDTO result) {
        SectionDTO section = new SectionDTO();
        section.setSection(name);
        section.setSource(result.getSource());
        section.setPeriodFrom(result.getPeriodFrom());
        section.setPeriodTo(result.getPeriodTo());
        List<MarketInventoryDemandDTO.IndicatorDTO> indicators = list == null ? List.of() : list;
        List<MarketInventoryDemandDTO.IndicatorDTO> available = indicators.stream()
                .filter(i -> MarketInventoryDemandDTO.STATUS_AVAILABLE.equals(i.getStatus())).toList();
        section.setAvailableIndicators(available.size());
        section.setTotalIndicators(indicators.size());
        section.setLatestDataDate(available.stream().map(MarketInventoryDemandDTO.IndicatorDTO::getPeriodEnd)
                .filter(Objects::nonNull).max(LocalDate::compareTo).orElse(null));

        if (!indicators.isEmpty() && available.size() == indicators.size()) {
            section.setStatus(MarketSummaryDTO.SECTION_AVAILABLE);
            return section;
        }
        boolean thin = indicators.stream()
                .anyMatch(i -> MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA.equals(i.getStatus()));
        section.setStatus(!available.isEmpty() ? MarketSummaryDTO.SECTION_PARTIAL
                : thin ? MarketSummaryDTO.SECTION_INSUFFICIENT_DATA : MarketSummaryDTO.SECTION_NO_DATA);
        List<String> missing = indicators.stream()
                .filter(i -> !MarketInventoryDemandDTO.STATUS_AVAILABLE.equals(i.getStatus()))
                .map(i -> i.getCode() + " " + i.getStatus()).toList();
        section.setStatusReason(missing.isEmpty() ? "No indicator was computed"
                : "Without a value: " + String.join(", ", missing));
        return section;
    }

    /** COMPLETE, PARTIAL, INSUFFICIENT_DATA or NO_DATA from the section statuses. */
    private static String status(List<SectionDTO> sections) {
        if (sections.stream().allMatch(s -> MarketSummaryDTO.SECTION_AVAILABLE.equals(s.getStatus()))) {
            return MarketSummaryDTO.STATUS_COMPLETE;
        }
        if (sections.stream().anyMatch(s -> MarketSummaryDTO.SECTION_AVAILABLE.equals(s.getStatus())
                || MarketSummaryDTO.SECTION_PARTIAL.equals(s.getStatus()))) {
            return MarketSummaryDTO.STATUS_PARTIAL;
        }
        if (sections.stream().anyMatch(s -> MarketSummaryDTO.SECTION_INSUFFICIENT_DATA.equals(s.getStatus()))) {
            return MarketSummaryDTO.STATUS_INSUFFICIENT_DATA;
        }
        return MarketSummaryDTO.STATUS_NO_DATA;
    }

    private static SectionDTO noData(SectionDTO section) {
        section.setStatus(MarketSummaryDTO.SECTION_NO_DATA);
        section.setStatusReason("The statistic service returned no " + section.getSection().toLowerCase(Locale.ROOT)
                .replace('_', ' ') + " section");
        return section;
    }

    /** Calendar months from the month of {@code from} to the month of {@code to}, both included; null without both. */
    private static Integer monthsBetween(LocalDate from, LocalDate to) {
        if (from == null || to == null) return null;
        return (int) ChronoUnit.MONTHS.between(from.withDayOfMonth(1), to.withDayOfMonth(1)) + 1;
    }
}
