package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.property.service.dto.EconomicIndicatorObservationDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.IndicatorDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO.OmittedMeasureDTO;
import com.geointelli.ai.property.service.entity.MarketEvidenceObservation;
import com.geointelli.ai.property.service.entity.MarketEvidenceType;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.MarketObservationKind;
import com.geointelli.ai.property.service.repository.EconomicIndicatorJdbcRepository;
import com.geointelli.ai.property.service.repository.JdbcRecordedSaleRepository;
import com.geointelli.ai.property.service.repository.MarketEvidenceObservationRepository;
import com.geointelli.ai.property.service.service.MarketInventoryDemandService;
import com.geointelli.ai.property.service.service.ReferenceDataScopeService;
import lombok.RequiredArgsConstructor;

/**
 * Computes the inventory and demand sections of a market summary (SCRUM-135). The market observations of the
 * period are read once; one provider is kept and only its ACTUAL observations that cover exactly one calendar month,
 * one per month and evidence type: a weekly, quarterly or yearly figure is never counted as a month.
 * Each indicator takes the provider's figures as they are and states the month or months it covers; a figure the
 * provider did not give leaves the indicator NO_DATA instead of counting it as zero. County population, migration
 * and employment come from the economic indicators of SCRUM-133.
 */
@Service
@RequiredArgsConstructor
public class MarketInventoryDemandServiceImpl implements MarketInventoryDemandService {

    private static final String COUNT = "COUNT";
    private static final String PERCENT = "PERCENT";
    private static final String NEWEST_MONTH = "NEWEST_MONTH";
    private static final String PERIOD_TOTAL = "PERIOD_TOTAL";
    private static final String YEAR_OVER_YEAR = "YEAR_OVER_YEAR";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** Rows read per page while looking for the newest calendar month; a market has a few rows per month. */
    private static final int LATEST_MONTH_PAGE = 100;
    /** Table of the economic indicators (migration V51), read for the county context. */
    static final String ECONOMIC_INDICATOR_TABLE = "economic_indicator_observations";

    /** Demand measures no imported evidence supports; returned with every answer. */
    private static final List<OmittedMeasureDTO> OMITTED = List.of(
            new OmittedMeasureDTO("PENDING_SALES", "Pending sales (homes under contract)",
                    "No authorized source of pending or under-contract listings is imported yet: the market evidence "
                            + "has recorded sales and active listings only, and the listing import (SCRUM-119) is not "
                            + "available"),
            new OmittedMeasureDTO("BUYER_ACTIVITY", "Buyer activity (showings, searches, listing views)",
                    "No source of buyer activity is imported"),
            new OmittedMeasureDTO("SALE_TO_LIST_RATIO", "Sale-to-list price ratio",
                    "The provider's median sale price and median asking price describe different homes; dividing "
                            + "one by the other would not measure what buyers pay against the asking price"),
            new OmittedMeasureDTO("RENTAL_DEMAND", "Rental demand (rented homes, vacancy)",
                    "Rent evidence (SCRUM-132) is not part of the available evidence yet"),
            new OmittedMeasureDTO("FINANCING_ACTIVITY", "Financing activity (loan applications, rates)",
                    "Financing data is outside the market evidence contract and is not imported"));

    private final MarketEvidenceObservationRepository observations;
    private final EconomicIndicatorJdbcRepository economicIndicators;
    private final ReferenceDataScopeService scopes;

    @Override
    @Transactional(readOnly = true)
    public MarketInventoryDemandDTO getInventoryDemand(MarketGeographyLevel level, String code, LocalDate from,
            LocalDate to, String source) {
        // invalid input -> 400, with the same code rules as GET /api/market-evidence
        if (level == null) throw new IllegalArgumentException("level is required");
        String normalisedCode = MarketEvidenceQueryServiceImpl.normaliseCode(level, code);
        if ((from == null) != (to == null)) {
            throw new IllegalArgumentException("Give both from and to, or neither for the last 12 months with data");
        }
        if (from != null && to.isBefore(from)) {
            throw new IllegalArgumentException("to must not be before from");
        }
        String normalisedSource = source == null || source.isBlank() ? null : source.trim().toUpperCase(Locale.ROOT);

        MarketInventoryDemandDTO result = new MarketInventoryDemandDTO();
        result.setGeographyLevel(level);
        result.setGeographyCode(normalisedCode);
        result.getOmittedMeasures().addAll(OMITTED);

        // default period: the 12 calendar months ending with the newest month that has actual monthly data (of the
        // requested provider, when one is given)
        if (from == null) {
            result.setDefaultPeriod(true);
            Optional<LocalDate> latest = latestMonthEnd(level, normalisedCode, normalisedSource);
            if (latest.isPresent()) {
                to = latest.get();
                from = to.withDayOfMonth(1).minusMonths(DEFAULT_PERIOD_MONTHS - 1L);
            }
        }
        result.setPeriodFrom(from);
        result.setPeriodTo(to);

        List<MarketEvidenceObservation> rows = from == null ? List.of()
                : observations.findInPeriod(level, normalisedCode, from, to);
        rows.stream().map(MarketEvidenceObservation::getGeographyName).filter(Objects::nonNull)
                .reduce((first, second) -> second).ifPresent(result::setGeographyName);

        Months months = selectProvider(result, rows, normalisedSource);
        addInventory(result.getInventory(), months);
        addDemand(result.getDemand(), months, level, normalisedCode);
        addCountyContext(result, level, normalisedCode, to);
        return result;
    }

    // ---------------------------------------------------------------- provider and months

    /** Whether the observation covers exactly one calendar month, the unit every indicator counts in. */
    static boolean isCalendarMonth(MarketEvidenceObservation o) {
        return o.getPeriodStart().getDayOfMonth() == 1
                && o.getPeriodEnd().equals(YearMonth.from(o.getPeriodStart()).atEndOfMonth());
    }

    /**
     * Whether a provider may be chosen when the caller names none. Our own monthly statistics of recorded deeds
     * (SCRUM-220, source {@value JdbcRecordedSaleRepository#SOURCE}) have sales only, cover more months than a
     * provider and reach the current, still incomplete month: chosen by the most-months rule they would push a
     * provider's sales and listings aside and move the default period onto their newest month. They are used only
     * when asked for by source. Also used by the area summary.
     */
    static boolean choosableByDefault(String source) {
        // SCRUM-221: the 3-month rows are not a provider either, and these panels read 1-month rows only
        return !JdbcRecordedSaleRepository.SOURCE.equals(source)
                && !JdbcRecordedSaleRepository.WINDOW_SOURCE.equals(source);
    }

    /**
     * End of the newest calendar month with an actual observation of the market (of the provider, when given;
     * otherwise of a provider that may be chosen by default). The rows come newest period first, so the first
     * monthly actual one is the newest month.
     */
    private Optional<LocalDate> latestMonthEnd(MarketGeographyLevel level, String code, String source) {
        Pageable page = PageRequest.of(0, LATEST_MONTH_PAGE);
        while (true) {
            Page<MarketEvidenceObservation> rows = observations.findMarket(level, code, null, source, null, null, page);
            for (MarketEvidenceObservation o : rows.getContent()) {
                if (o.getObservationKind() == MarketObservationKind.ACTUAL && isCalendarMonth(o)
                        && (source != null || choosableByDefault(o.getSource()))) {
                    return Optional.of(o.getPeriodEnd());
                }
            }
            if (!rows.hasNext()) return Optional.empty();
            page = rows.nextPageable();
        }
    }

    /**
     * The chosen provider's actual observations, one per month: sales and listings separately, oldest first.
     *
     * @param noDataReason why there is nothing to compute from; null when the provider has observations
     */
    private record Months(String source, TreeMap<LocalDate, MarketEvidenceObservation> sales,
            TreeMap<LocalDate, MarketEvidenceObservation> listings, String noDataReason) {
    }

    /**
     * Chooses the provider (the given one, or among those {@link #choosableByDefault choosable by default} the one
     * with the most calendar months) and fills the provenance fields. Only calendar-month observations are months:
     * a weekly or quarterly figure read as a month would make the sales and listings counts, and every ratio built
     * on them, wrong.
     */
    private static Months selectProvider(MarketInventoryDemandDTO result, List<MarketEvidenceObservation> rows,
            String source) {
        Map<String, TreeSet<LocalDate>> monthsBySource = new LinkedHashMap<>();
        Set<String> actualSources = new TreeSet<>();
        for (MarketEvidenceObservation o : rows) {
            if (o.getObservationKind() != MarketObservationKind.ACTUAL) continue;
            actualSources.add(o.getSource());
            if (isCalendarMonth(o)) {
                monthsBySource.computeIfAbsent(o.getSource(), s -> new TreeSet<>()).add(o.getPeriodStart());
            }
        }
        String chosen = source != null ? source : monthsBySource.entrySet().stream()
                .filter(e -> choosableByDefault(e.getKey()))
                .max(Comparator.<Map.Entry<String, TreeSet<LocalDate>>>comparingInt(e -> e.getValue().size())
                        .thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                .map(Map.Entry::getKey).orElse(null);

        result.setSource(chosen);
        actualSources.stream().filter(s -> !s.equals(chosen)).forEach(result.getOtherSources()::add);
        result.setEstimatesExcluded((int) rows.stream()
                .filter(o -> o.getObservationKind() == MarketObservationKind.ESTIMATE)
                .filter(o -> chosen == null || chosen.equals(o.getSource())).count());
        result.setNonMonthlyExcluded((int) rows.stream()
                .filter(o -> o.getObservationKind() == MarketObservationKind.ACTUAL && !isCalendarMonth(o))
                .filter(o -> chosen == null || chosen.equals(o.getSource())).count());

        // one row per calendar month and type (the table holds one per source, type, market and period)
        TreeMap<LocalDate, MarketEvidenceObservation> sales = new TreeMap<>();
        TreeMap<LocalDate, MarketEvidenceObservation> listings = new TreeMap<>();
        for (MarketEvidenceObservation o : rows) {
            if (o.getObservationKind() != MarketObservationKind.ACTUAL || !o.getSource().equals(chosen)
                    || !isCalendarMonth(o)) continue;
            (o.getEvidenceType() == MarketEvidenceType.SALE ? sales : listings).putIfAbsent(o.getPeriodStart(), o);
        }
        String reason = null;
        if (sales.isEmpty() && listings.isEmpty()) {
            String from = source != null ? " from " + source : "";
            if (result.getPeriodFrom() == null) {
                reason = "No actual calendar-month market evidence has been imported for this market" + from
                        + " (estimates and weekly, quarterly or yearly figures are not used)";
            } else if (result.getNonMonthlyExcluded() > 0) {
                reason = "No actual calendar-month market evidence for this market and period" + from + "; "
                        + result.getNonMonthlyExcluded() + " observations of other periods (weekly, quarterly or "
                        + "yearly) are not used";
            } else {
                reason = "No actual market evidence for this market and period" + from;
            }
        }
        return new Months(chosen, sales, listings, reason);
    }

    // ---------------------------------------------------------------- inventory

    private static void addInventory(List<IndicatorDTO> out, Months m) {
        String listingsMissing = m.noDataReason() != null ? m.noDataReason()
                : "No actual listing (ASKING) observation for this market and period";

        out.add(newestMonth("ACTIVE_LISTINGS", "Active listings", "Homes offered for sale in the newest month with "
                + "listing data", COUNT, m, m.listings(), MarketEvidenceObservation::getActiveListingCount,
                listingsMissing, "active listings"));
        out.add(periodFigure("ACTIVE_LISTINGS_AVERAGE", "Active listings, monthly average", "Average of the monthly "
                + "active listings over the months of the period that report them", m, m.listings(),
                MarketEvidenceObservation::getActiveListingCount, true, listingsMissing, "active listings"));
        out.add(periodFigure("NEW_LISTINGS", "New listings", "Homes newly put on the market, summed over the months of "
                + "the period that report them", m, m.listings(), MarketEvidenceObservation::getNewListingCount, false,
                listingsMissing, "new listings"));
        out.add(newestMonth("MEDIAN_DAYS_ON_MARKET", "Median days on market", "The provider's median number of days "
                + "the listings of the newest month have been on the market", "DAYS", m, m.listings(),
                MarketEvidenceObservation::getMedianDaysOnMarket, listingsMissing, "median days on market"));
        out.add(priceReducedShare(m, listingsMissing));
        out.add(monthsOfSupply(m, listingsMissing));
    }

    /** Listings with a price reduction in the newest month that reports both figures, as a share of active ones. */
    private static IndicatorDTO priceReducedShare(Months m, String listingsMissing) {
        IndicatorDTO i = indicator("PRICE_REDUCED_SHARE", "Price-reduced share", "Listings with a price reduction "
                + "divided by the active listings of the same month, times 100", PERCENT, NEWEST_MONTH, m.source());
        if (m.listings().isEmpty()) return noData(i, listingsMissing);
        MarketEvidenceObservation month = newest(m.listings(),
                o -> o.getPriceReducedCount() != null && o.getActiveListingCount() != null);
        if (month == null) return noData(i, "The provider does not report price reductions with active listings");
        covers(i, month, 1);
        if (month.getActiveListingCount() < MIN_SAMPLE) {
            return insufficient(i, month.getActiveListingCount() + " active listings in " + label(month)
                    + ", at least " + MIN_SAMPLE + " are needed");
        }
        return available(i, percent(month.getPriceReducedCount(), month.getActiveListingCount()));
    }

    /** Active listings of the newest month divided by the average monthly recorded sales of the period. */
    private static IndicatorDTO monthsOfSupply(Months m, String listingsMissing) {
        IndicatorDTO i = indicator("MONTHS_OF_SUPPLY", "Months of supply", "Active listings of the newest month "
                + "divided by the average monthly recorded sales of the period: how many months the homes for sale "
                + "would last at the recent pace of sales", "MONTHS", NEWEST_MONTH, m.source());
        if (m.listings().isEmpty()) return noData(i, listingsMissing);
        MarketEvidenceObservation month = newest(m.listings(), o -> o.getActiveListingCount() != null);
        if (month == null) return noData(i, "The provider does not report active listings");
        List<Integer> sales = figures(m.sales(), MarketEvidenceObservation::getSaleCount);
        if (sales.isEmpty()) {
            return noData(i, "No actual recorded-sales (SALE) observation for this market and period");
        }
        covers(i, month, sales.size());
        int total = sales.stream().mapToInt(Integer::intValue).sum();
        if (sales.size() < MIN_MONTHS) {
            return insufficient(i, sales.size() + " months of recorded sales, at least " + MIN_MONTHS + " are needed");
        }
        if (total < MIN_SAMPLE) {
            return insufficient(i, total + " recorded sales over the period, at least " + MIN_SAMPLE + " are needed");
        }
        BigDecimal averageSales = BigDecimal.valueOf(total).divide(BigDecimal.valueOf(sales.size()), 6,
                RoundingMode.HALF_UP);
        return available(i, BigDecimal.valueOf(month.getActiveListingCount())
                .divide(averageSales, 1, RoundingMode.HALF_UP));
    }

    // ---------------------------------------------------------------- demand

    private void addDemand(List<IndicatorDTO> out, Months m, MarketGeographyLevel level, String code) {
        String salesMissing = m.noDataReason() != null ? m.noDataReason()
                : "No actual recorded-sales (SALE) observation for this market and period";

        out.add(newestMonth("RECORDED_SALES", "Recorded sales", "Closed sales recorded in the newest month with sales "
                + "data", COUNT, m, m.sales(), MarketEvidenceObservation::getSaleCount, salesMissing,
                "recorded sales"));
        out.add(periodFigure("RECORDED_SALES_TOTAL", "Recorded sales, period total", "Closed sales summed over the "
                + "months of the period that report them", m, m.sales(), MarketEvidenceObservation::getSaleCount,
                false, salesMissing, "recorded sales"));
        out.add(salesChange(m, salesMissing, level, code));
        out.add(absorptionRate(m));
    }

    /** Newest month's recorded sales against the same month one year earlier, from the same provider. */
    private IndicatorDTO salesChange(Months m, String salesMissing, MarketGeographyLevel level, String code) {
        IndicatorDTO i = indicator("RECORDED_SALES_CHANGE", "Recorded sales, change over one year", "Recorded sales "
                + "of the newest month compared with the same month one year earlier, in percent", PERCENT,
                YEAR_OVER_YEAR, m.source());
        if (m.sales().isEmpty()) return noData(i, salesMissing);
        MarketEvidenceObservation month = newest(m.sales(), o -> o.getSaleCount() != null);
        if (month == null) return noData(i, "The provider does not report recorded sales counts");
        covers(i, month, 1);
        LocalDate yearEarlier = month.getPeriodStart().minusYears(1);
        MarketEvidenceObservation previous = observations
                .findInPeriod(level, code, yearEarlier, YearMonth.from(yearEarlier).atEndOfMonth()).stream()
                .filter(o -> o.getObservationKind() == MarketObservationKind.ACTUAL)
                .filter(o -> o.getEvidenceType() == MarketEvidenceType.SALE && o.getSource().equals(m.source()))
                .filter(o -> isCalendarMonth(o) && o.getPeriodStart().equals(yearEarlier) && o.getSaleCount() != null)
                .findFirst().orElse(null);
        i.setPreviousPeriodStart(yearEarlier);
        i.setPreviousPeriodEnd(previous != null ? previous.getPeriodEnd() : YearMonth.from(yearEarlier).atEndOfMonth());
        if (previous == null) {
            return insufficient(i, "No actual recorded-sales observation for " + YearMonth.from(yearEarlier)
                    + " to compare " + label(month) + " with");
        }
        i.setObservations(2);
        i.setPreviousValue(BigDecimal.valueOf(previous.getSaleCount()));
        if (previous.getSaleCount() < MIN_SAMPLE) {
            return insufficient(i, previous.getSaleCount() + " recorded sales in " + label(previous) + ", at least "
                    + MIN_SAMPLE + " are needed to compare with");
        }
        return available(i, change(BigDecimal.valueOf(month.getSaleCount()),
                BigDecimal.valueOf(previous.getSaleCount())));
    }

    /** Recorded sales of the newest month that has both figures, as a share of that month's active listings. */
    private static IndicatorDTO absorptionRate(Months m) {
        IndicatorDTO i = indicator("ABSORPTION_RATE", "Absorption rate", "Recorded sales divided by the active "
                + "listings of the same month, times 100: the share of the homes for sale that buyers took that "
                + "month", PERCENT, NEWEST_MONTH, m.source());
        if (m.noDataReason() != null) return noData(i, m.noDataReason());
        MarketEvidenceObservation listing = null;
        MarketEvidenceObservation sale = null;
        for (LocalDate start : m.sales().descendingKeySet()) {
            MarketEvidenceObservation s = m.sales().get(start);
            MarketEvidenceObservation l = m.listings().get(start);
            if (s.getSaleCount() != null && l != null && l.getActiveListingCount() != null) {
                sale = s;
                listing = l;
                break;
            }
        }
        if (sale == null) {
            return noData(i, "No month of the period has both recorded sales and active listings from "
                    + m.source());
        }
        covers(i, sale, 1);
        if (listing.getActiveListingCount() < MIN_SAMPLE) {
            return insufficient(i, listing.getActiveListingCount() + " active listings in " + label(listing)
                    + ", at least " + MIN_SAMPLE + " are needed");
        }
        return available(i, percent(sale.getSaleCount(), listing.getActiveListingCount()));
    }

    // ---------------------------------------------------------------- county population, migration, employment

    private void addCountyContext(MarketInventoryDemandDTO result, MarketGeographyLevel level, String code,
            LocalDate to) {
        IndicatorDTO population = indicator("POPULATION_CHANGE", "Population change", "County population of the "
                + "newest year compared with the year before, in percent (Census Bureau population estimates, "
                + "July 1)", PERCENT, YEAR_OVER_YEAR, "CENSUS_PEP");
        IndicatorDTO migration = indicator("NET_MIGRATION", "Net migration", "People who moved into the county minus "
                + "people who left it, in the newest year (Census Bureau estimates, July 1 to June 30)", "PERSONS",
                "NEWEST_YEAR", "CENSUS_PEP");
        IndicatorDTO employment = indicator("EMPLOYMENT_CHANGE", "Employment change", "County employment of the "
                + "newest month compared with the same month one year earlier, in percent (BLS Local Area "
                + "Unemployment Statistics, model-based estimates)", PERCENT, YEAR_OVER_YEAR, "BLS_LAUS");
        result.getDemand().addAll(List.of(population, migration, employment));

        if (level != MarketGeographyLevel.COUNTY) {
            String reason = "Published per county only: ask for level=COUNTY with the county's FIPS code";
            List.of(population, migration, employment).forEach(i -> noData(i, reason));
            return;
        }
        if (!scopes.hasTable(ECONOMIC_INDICATOR_TABLE)) {
            // migration V51 not applied on this database: the market indicators still answer
            String reason = "Economic indicators are not set up on this server yet (migration V51 not applied)";
            List.of(population, migration, employment).forEach(i -> noData(i, reason));
            return;
        }

        List<EconomicIndicatorObservationDTO> populations = economicIndicators.findObservations("POPULATION", code,
                false, null, to);
        yearOverYear(population, populations, "population estimate", p -> p.periodEnd().minusYears(1));

        List<EconomicIndicatorObservationDTO> migrations = economicIndicators.findObservations("NET_MIGRATION", code,
                false, null, to);
        if (migrations.isEmpty()) {
            noData(migration, "No net migration estimate imported for county " + code
                    + (to != null ? " up to " + to : ""));
        } else {
            EconomicIndicatorObservationDTO newest = migrations.get(migrations.size() - 1);
            migration.setPeriodStart(newest.periodStart());
            migration.setPeriodEnd(newest.periodEnd());
            migration.setObservations(1);
            available(migration, newest.value());
        }

        List<EconomicIndicatorObservationDTO> employments = economicIndicators.findObservations("EMPLOYMENT", code,
                true, null, to);
        yearOverYear(employment, employments, "employment estimate", p -> p.periodStart().minusYears(1));

        if (result.getGeographyName() == null) {
            populations.stream().map(EconomicIndicatorObservationDTO::geographyName).filter(Objects::nonNull)
                    .reduce((first, second) -> second).ifPresent(result::setGeographyName);
        }
    }

    /** Newest value against the one a year earlier ({@code previousKey} gives its start or end date). */
    private static void yearOverYear(IndicatorDTO i, List<EconomicIndicatorObservationDTO> values, String what,
            Function<EconomicIndicatorObservationDTO, LocalDate> previousKey) {
        if (values.isEmpty()) {
            noData(i, "No " + what + " imported for this county");
            return;
        }
        EconomicIndicatorObservationDTO newest = values.get(values.size() - 1);
        i.setPeriodStart(newest.periodStart());
        i.setPeriodEnd(newest.periodEnd());
        i.setObservations(1);
        LocalDate wanted = previousKey.apply(newest);
        EconomicIndicatorObservationDTO previous = values.stream()
                .filter(v -> v.periodStart().equals(wanted) || v.periodEnd().equals(wanted))
                .findFirst().orElse(null);
        if (previous == null) {
            insufficient(i, "No " + what + " one year before " + newest.period() + " to compare with");
            return;
        }
        i.setPreviousValue(previous.value());
        i.setPreviousPeriodStart(previous.periodStart());
        i.setPreviousPeriodEnd(previous.periodEnd());
        i.setObservations(2);
        if (previous.value() == null || previous.value().signum() <= 0) {
            insufficient(i, "The " + what + " of " + previous.period() + " is zero");
            return;
        }
        available(i, change(newest.value(), previous.value()));
    }

    // ---------------------------------------------------------------- shared builders

    /** The figure of the newest month that reports it. */
    private static IndicatorDTO newestMonth(String code, String name, String definition, String unit, Months m,
            TreeMap<LocalDate, MarketEvidenceObservation> months, Function<MarketEvidenceObservation, ?> figure,
            String missing, String what) {
        IndicatorDTO i = indicator(code, name, definition, unit, NEWEST_MONTH, m.source());
        if (months.isEmpty()) return noData(i, missing);
        MarketEvidenceObservation month = newest(months, o -> figure.apply(o) != null);
        if (month == null) return noData(i, "The provider does not report " + what + " for this market and period");
        covers(i, month, 1);
        Object value = figure.apply(month);
        return available(i, value instanceof BigDecimal b ? b : BigDecimal.valueOf(((Number) value).longValue()));
    }

    /** Total or monthly average of a count over the months of the period that report it. */
    private static IndicatorDTO periodFigure(String code, String name, String definition, Months m,
            TreeMap<LocalDate, MarketEvidenceObservation> months, Function<MarketEvidenceObservation, Integer> figure,
            boolean average, String missing, String what) {
        IndicatorDTO i = indicator(code, name, definition, COUNT, average ? "PERIOD_MONTHLY_AVERAGE" : PERIOD_TOTAL,
                m.source());
        if (months.isEmpty()) return noData(i, missing);
        List<MarketEvidenceObservation> reporting = months.values().stream().filter(o -> figure.apply(o) != null)
                .toList();
        if (reporting.isEmpty()) {
            return noData(i, "The provider does not report " + what + " for this market and period");
        }
        i.setPeriodStart(reporting.get(0).getPeriodStart());
        i.setPeriodEnd(reporting.get(reporting.size() - 1).getPeriodEnd());
        i.setObservations(reporting.size());
        if (reporting.size() < MIN_MONTHS) {
            return insufficient(i, reporting.size() + " months of " + what + ", at least " + MIN_MONTHS
                    + " are needed");
        }
        long total = reporting.stream().mapToLong(o -> figure.apply(o)).sum();
        return available(i, average
                ? BigDecimal.valueOf(total).divide(BigDecimal.valueOf(reporting.size()), 1, RoundingMode.HALF_UP)
                : BigDecimal.valueOf(total));
    }

    private static IndicatorDTO indicator(String code, String name, String definition, String unit, String period,
            String source) {
        IndicatorDTO i = new IndicatorDTO();
        i.setCode(code);
        i.setName(name);
        i.setDefinition(definition);
        i.setUnit(unit);
        i.setPeriod(period);
        i.setSource(source);
        return i;
    }

    private static MarketEvidenceObservation newest(TreeMap<LocalDate, MarketEvidenceObservation> months,
            java.util.function.Predicate<MarketEvidenceObservation> reports) {
        return months.descendingMap().values().stream().filter(reports).findFirst().orElse(null);
    }

    private static List<Integer> figures(TreeMap<LocalDate, MarketEvidenceObservation> months,
            Function<MarketEvidenceObservation, Integer> figure) {
        List<Integer> values = new ArrayList<>();
        months.values().stream().map(figure).filter(Objects::nonNull).forEach(values::add);
        return values;
    }

    private static void covers(IndicatorDTO i, MarketEvidenceObservation month, int observations) {
        i.setPeriodStart(month.getPeriodStart());
        i.setPeriodEnd(month.getPeriodEnd());
        i.setObservations(observations);
    }

    private static IndicatorDTO available(IndicatorDTO i, BigDecimal value) {
        i.setValue(value);
        i.setStatus(MarketInventoryDemandDTO.STATUS_AVAILABLE);
        i.setStatusReason(null);
        return i;
    }

    private static IndicatorDTO insufficient(IndicatorDTO i, String reason) {
        i.setValue(null);
        i.setStatus(MarketInventoryDemandDTO.STATUS_INSUFFICIENT_DATA);
        i.setStatusReason(reason);
        return i;
    }

    private static IndicatorDTO noData(IndicatorDTO i, String reason) {
        i.setValue(null);
        i.setStatus(MarketInventoryDemandDTO.STATUS_NO_DATA);
        i.setStatusReason(reason);
        return i;
    }

    private static BigDecimal percent(int part, int whole) {
        return BigDecimal.valueOf(part).multiply(HUNDRED).divide(BigDecimal.valueOf(whole), 1, RoundingMode.HALF_UP);
    }

    private static BigDecimal change(BigDecimal newest, BigDecimal previous) {
        return newest.subtract(previous).multiply(HUNDRED).divide(previous, 1, RoundingMode.HALF_UP);
    }

    private static String label(MarketEvidenceObservation month) {
        return YearMonth.from(month.getPeriodStart()).toString();
    }
}
