package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.BlockDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.ListingStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.RentStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.RentsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.SalesStatisticsDTO;
import com.geointelli.ai.property.service.entity.MarketEvidenceObservation;
import com.geointelli.ai.property.service.entity.MarketEvidenceType;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.MarketObservationKind;
import com.geointelli.ai.property.service.entity.RentEvidenceObservation;
import com.geointelli.ai.property.service.entity.RentEvidenceType;
import com.geointelli.ai.property.service.entity.RentGeographyLevel;
import com.geointelli.ai.property.service.entity.RentObservationKind;
import com.geointelli.ai.property.service.entity.RentPeriod;
import com.geointelli.ai.property.service.repository.MarketEvidenceObservationRepository;
import com.geointelli.ai.property.service.repository.RentEvidenceObservationRepository;
import com.geointelli.ai.property.service.service.MarketPriceStatisticsService;
import lombok.RequiredArgsConstructor;

/**
 * Computes the price section of a market summary from the market evidence observations (SCRUM-134). The
 * observations of the period are read once and split by evidence type; each block keeps one provider and only
 * its ACTUAL calendar-month observations. Figures are taken from the provider's monthly values as they are:
 * nothing is estimated, and sale and asking values are never combined. The rent blocks read the rent evidence of
 * SCRUM-132 separately, with the rent rules of {@link MarketPriceStatisticsService}.
 *
 * <p>Months and the default provider follow the same rules as the area summary and the inventory and demand
 * indicators (SCRUM-135), so the three answer alike for the same market.
 */
@Service
@RequiredArgsConstructor
public class MarketPriceStatisticsServiceImpl implements MarketPriceStatisticsService {

    /** Rows read per page while looking for the newest month of the default period. */
    private static final int LATEST_MONTH_PAGE = 100;

    /**
     * Sources never chosen when the caller names none: our own statistics of recorded deeds, monthly (SCRUM-220)
     * and over 3-month windows (SCRUM-221). They cover more months than a provider and reach the current, still
     * incomplete month, so the most-months rule would push a provider aside. Same rule as
     * {@code MarketInventoryDemandServiceImpl.choosableByDefault} on master (values of
     * {@code JdbcRecordedSaleRepository.SOURCE} and {@code WINDOW_SOURCE}), written out here because this branch
     * predates it; replace with a call to it once the branch has master.
     */
    static final Set<String> NOT_CHOSEN_BY_DEFAULT = Set.of("COUNTY_APPRAISER_SALES", "COUNTY_APPRAISER_SALES_3M");

    private final MarketEvidenceObservationRepository observations;
    private final RentEvidenceObservationRepository rentObservations;

    @Override
    @Transactional(readOnly = true)
    public MarketPriceStatisticsDTO getPriceStatistics(MarketGeographyLevel level, String code, LocalDate from,
            LocalDate to, String source, String rentSource) {
        // invalid input -> 400, with the same code rules as GET /api/market-evidence
        if (level == null) throw new IllegalArgumentException("level is required");
        String normalisedCode = MarketEvidenceQueryServiceImpl.normaliseCode(level, code);
        if ((from == null) != (to == null)) {
            throw new IllegalArgumentException("Give both from and to, or neither for the last 12 months with data");
        }
        if (from != null && to.isBefore(from)) {
            throw new IllegalArgumentException("to must not be before from");
        }
        String normalisedSource = normaliseSource(source);
        boolean periodGiven = from != null;

        MarketPriceStatisticsDTO result = new MarketPriceStatisticsDTO();
        result.setGeographyLevel(level);
        result.setGeographyCode(normalisedCode);
        // rents do not depend on the market evidence period: computed first, so a market without sales still gets them
        result.setRents(rents(level, normalisedCode, periodGiven ? from : null, periodGiven ? to : null,
                normaliseSource(rentSource)));

        // default period: the 12 calendar months ending with the newest calendar month that has actual data of the
        // requested provider, or of a provider that may be chosen by default
        if (from == null) {
            result.setDefaultPeriod(true);
            LatestMonth latest = latestMonth(level, normalisedCode, normalisedSource);
            if (latest.end() == null) {
                result.setSales(noLatestMonth(new SalesStatisticsDTO(), normalisedSource,
                        latest.notChosen().get(MarketEvidenceType.SALE)));
                result.setListings(noLatestMonth(new ListingStatisticsDTO(), normalisedSource,
                        latest.notChosen().get(MarketEvidenceType.ASKING)));
                return result;
            }
            to = latest.end();
            from = to.withDayOfMonth(1).minusMonths(DEFAULT_PERIOD_MONTHS - 1L);
        }
        result.setPeriodFrom(from);
        result.setPeriodTo(to);

        List<MarketEvidenceObservation> rows = observations.findInPeriod(level, normalisedCode, from, to);
        rows.stream().map(MarketEvidenceObservation::getGeographyName).filter(Objects::nonNull)
                .reduce((first, second) -> second).ifPresent(result::setGeographyName);

        result.setSales(sales(ofType(rows, MarketEvidenceType.SALE), normalisedSource));
        result.setListings(listings(ofType(rows, MarketEvidenceType.ASKING), normalisedSource));
        return result;
    }

    /** Whether a provider may be chosen when the caller names none; see {@link #NOT_CHOSEN_BY_DEFAULT}. */
    static boolean choosableByDefault(String source) {
        return !NOT_CHOSEN_BY_DEFAULT.contains(source);
    }

    // ---------------------------------------------------------------- default period

    /**
     * End of the newest calendar month with an actual observation, or null when there is none.
     *
     * @param notChosen when {@code end} is null and no source was given: per evidence type, the sources that do
     *                  have actual calendar months but are not chosen by default (to name them to the caller)
     */
    private record LatestMonth(LocalDate end, Map<MarketEvidenceType, Set<String>> notChosen) {
    }

    /** Rows come newest period first, so the first usable one is the newest month. */
    private LatestMonth latestMonth(MarketGeographyLevel level, String code, String source) {
        Map<MarketEvidenceType, Set<String>> notChosen = new EnumMap<>(MarketEvidenceType.class);
        Pageable page = PageRequest.of(0, LATEST_MONTH_PAGE);
        while (true) {
            Page<MarketEvidenceObservation> rows = observations.findMarket(level, code, null, source, null, null, page);
            for (MarketEvidenceObservation o : rows.getContent()) {
                if (o.getObservationKind() != MarketObservationKind.ACTUAL
                        || !MarketInventoryDemandServiceImpl.isCalendarMonth(o)) continue;
                if (source != null || choosableByDefault(o.getSource())) {
                    return new LatestMonth(o.getPeriodEnd(), Map.of());
                }
                notChosen.computeIfAbsent(o.getEvidenceType(), t -> new TreeSet<>()).add(o.getSource());
            }
            if (!rows.hasNext()) return new LatestMonth(null, notChosen);
            page = rows.nextPageable();
        }
    }

    private static <T extends BlockDTO> T noLatestMonth(T block, String source, Set<String> notChosen) {
        String notUsed = " (estimates and weekly, quarterly or 3-month figures are not used)";
        if (source != null) {
            block.setSource(source);
            return noData(block, "No actual calendar-month market evidence from " + source
                    + " has been imported for this market" + notUsed);
        }
        if (notChosen != null) {
            block.getOtherSources().addAll(notChosen);
            return noData(block, "No provider chosen by default has actual monthly data for this market; "
                    + String.join(", ", notChosen) + " is used only when asked for with source");
        }
        return noData(block, "No actual calendar-month market evidence has been imported for this market" + notUsed);
    }

    // ---------------------------------------------------------------- blocks

    /** Recorded sales block: the sample is the number of sales over the months used. */
    private SalesStatisticsDTO sales(List<MarketEvidenceObservation> rows, String source) {
        SalesStatisticsDTO block = new SalesStatisticsDTO();
        List<MarketEvidenceObservation> months = selectMonths(block, rows, source, "SALE");
        if (months.isEmpty()) return block;

        Integer saleCount = sum(months, MarketEvidenceObservation::getSaleCount);
        block.setSaleCount(saleCount);
        if (!checkSample(block, saleCount, "recorded sales")) return block;

        // prices only from months with enough sales of their own: a month with a handful of sales (such as the
        // current month, still being recorded) gives a median that says little about the market
        List<MarketEvidenceObservation> priced = months.stream()
                .filter(o -> o.getSaleCount() != null && o.getSaleCount() >= MIN_SAMPLE).toList();
        block.setMonthsUnderMinimumSample(months.size() - priced.size());
        if (priced.isEmpty()) {
            insufficient(block, "No month has at least " + MIN_SAMPLE + " recorded sales of its own");
            return block;
        }
        MarketEvidenceObservation newest = priced.get(priced.size() - 1);
        List<BigDecimal> medians = values(priced, MarketEvidenceObservation::getMedianSalePrice);
        block.setLatestMonthStart(newest.getPeriodStart());
        block.setLatestMonthSaleCount(newest.getSaleCount());
        block.setLatestMedianSalePrice(newest.getMedianSalePrice());
        block.setLatestMedianSalePricePerSqft(newest.getMedianSalePricePerSqft());
        block.setLowestMonthlyMedianSalePrice(medians.stream().min(Comparator.naturalOrder()).orElse(null));
        block.setHighestMonthlyMedianSalePrice(medians.stream().max(Comparator.naturalOrder()).orElse(null));
        block.setMedianSalePriceChangePercent(changePercent(medians));
        return block;
    }

    /** Listings block: the sample is the number of active listings in the newest month. */
    private ListingStatisticsDTO listings(List<MarketEvidenceObservation> rows, String source) {
        ListingStatisticsDTO block = new ListingStatisticsDTO();
        List<MarketEvidenceObservation> months = selectMonths(block, rows, source, "ASKING");
        if (months.isEmpty()) return block;

        MarketEvidenceObservation newest = months.get(months.size() - 1);
        block.setActiveListingCount(newest.getActiveListingCount());
        block.setNewListingCount(sum(months, MarketEvidenceObservation::getNewListingCount));
        if (!checkSample(block, newest.getActiveListingCount(), "active listings in the newest month")) return block;

        // the lowest, highest and change use only months with enough active listings of their own, like the newest
        List<MarketEvidenceObservation> priced = months.stream()
                .filter(o -> o.getActiveListingCount() != null && o.getActiveListingCount() >= MIN_SAMPLE).toList();
        block.setMonthsUnderMinimumSample(months.size() - priced.size());
        List<BigDecimal> medians = values(priced, MarketEvidenceObservation::getMedianAskingPrice);
        block.setLatestMedianAskingPrice(newest.getMedianAskingPrice());
        block.setLatestMedianAskingPricePerSqft(newest.getMedianAskingPricePerSqft());
        block.setLowestMonthlyMedianAskingPrice(medians.stream().min(Comparator.naturalOrder()).orElse(null));
        block.setHighestMonthlyMedianAskingPrice(medians.stream().max(Comparator.naturalOrder()).orElse(null));
        block.setMedianAskingPriceChangePercent(changePercent(medians));
        block.setLatestMedianDaysOnMarket(newest.getMedianDaysOnMarket());
        return block;
    }

    /**
     * Chooses the provider of a block and returns its actual calendar-month observations, oldest first. Fills the
     * provenance fields of the block; sets NO_DATA and returns an empty list when nothing is usable. Observations of
     * other periods (weekly, quarterly, 3-month windows) are never months: read as one they would count the same
     * sales several times.
     */
    private List<MarketEvidenceObservation> selectMonths(BlockDTO block, List<MarketEvidenceObservation> rows,
            String source, String typeLabel) {
        // months per provider; a calendar month has one row per provider and type (unique key of the table)
        Map<String, TreeMap<LocalDate, MarketEvidenceObservation>> bySource = new TreeMap<>();
        for (MarketEvidenceObservation o : rows) {
            if (o.getObservationKind() != MarketObservationKind.ACTUAL
                    || !MarketInventoryDemandServiceImpl.isCalendarMonth(o)) continue;
            bySource.computeIfAbsent(o.getSource(), s -> new TreeMap<>()).putIfAbsent(o.getPeriodStart(), o);
        }

        String chosen = source != null ? source : bySource.entrySet().stream()
                .filter(e -> choosableByDefault(e.getKey()))
                .max(Comparator.<Map.Entry<String, TreeMap<LocalDate, MarketEvidenceObservation>>>comparingInt(
                        e -> e.getValue().size()).thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                .map(Map.Entry::getKey).orElse(null);

        block.setSource(chosen);
        block.setEstimatesExcluded((int) rows.stream()
                .filter(o -> o.getObservationKind() == MarketObservationKind.ESTIMATE)
                .filter(o -> chosen == null || chosen.equals(o.getSource())).count());
        block.setNonMonthlyExcluded((int) rows.stream()
                .filter(o -> o.getObservationKind() == MarketObservationKind.ACTUAL
                        && !MarketInventoryDemandServiceImpl.isCalendarMonth(o))
                .filter(o -> chosen == null || chosen.equals(o.getSource())).count());
        bySource.keySet().stream().filter(s -> !s.equals(chosen)).forEach(block.getOtherSources()::add);

        List<MarketEvidenceObservation> months = chosen == null || !bySource.containsKey(chosen)
                ? List.of() : new ArrayList<>(bySource.get(chosen).values());
        if (months.isEmpty()) {
            String from = source != null ? " from " + source : "";
            if (chosen == null && !bySource.isEmpty()) {
                noData(block, "No provider chosen by default has actual monthly " + typeLabel + " observations for "
                        + "this market and period; " + String.join(", ", bySource.keySet())
                        + " is used only when asked for with source");
            } else if (block.getNonMonthlyExcluded() > 0) {
                noData(block, "No actual calendar-month " + typeLabel + " observation for this market and period"
                        + from + "; " + block.getNonMonthlyExcluded() + " observations of other periods (weekly, "
                        + "quarterly or 3-month) are not used");
            } else {
                noData(block, "No actual " + typeLabel + " observation for this market and period" + from);
            }
            return months;
        }

        block.setMonths(months.size());
        block.setFirstPeriodStart(months.get(0).getPeriodStart());
        block.setLatestPeriodEnd(months.get(months.size() - 1).getPeriodEnd());
        block.setSourceReleaseDate(months.stream().map(MarketEvidenceObservation::getSourceReleaseDate)
                .filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null));
        return months;
    }

    /** Sets AVAILABLE, or INSUFFICIENT_DATA with its reason when the months or the sample are below the minimum. */
    private static boolean checkSample(BlockDTO block, Integer sample, String sampleLabel) {
        if (block.getMonths() < MIN_MONTHS) {
            insufficient(block, block.getMonths() + (block.getMonths() == 1 ? " month" : " months")
                    + " of data, at least " + MIN_MONTHS + " are needed");
            return false;
        }
        if (sample == null) {
            insufficient(block, "The provider reports no " + sampleLabel);
            return false;
        }
        if (sample < MIN_SAMPLE) {
            insufficient(block, sample + " " + sampleLabel + ", at least " + MIN_SAMPLE + " are needed");
            return false;
        }
        block.setStatus(MarketPriceStatisticsDTO.STATUS_AVAILABLE);
        return true;
    }

    private static void insufficient(BlockDTO block, String reason) {
        block.setStatus(MarketPriceStatisticsDTO.STATUS_INSUFFICIENT_DATA);
        block.setStatusReason(reason);
    }

    private static <T extends BlockDTO> T noData(T block, String reason) {
        block.setStatus(MarketPriceStatisticsDTO.STATUS_NO_DATA);
        block.setStatusReason(reason);
        return block;
    }

    private static List<MarketEvidenceObservation> ofType(List<MarketEvidenceObservation> rows,
            MarketEvidenceType type) {
        return rows.stream().filter(o -> o.getEvidenceType() == type).toList();
    }

    /** Sum of a count over the months, ignoring months without it; null when no month has it. */
    private static Integer sum(List<MarketEvidenceObservation> months,
            Function<MarketEvidenceObservation, Integer> count) {
        List<Integer> known = months.stream().map(count).filter(Objects::nonNull).toList();
        return known.isEmpty() ? null : known.stream().mapToInt(Integer::intValue).sum();
    }

    /** The months' values in time order, without the months that do not report it. */
    private static List<BigDecimal> values(List<MarketEvidenceObservation> months,
            Function<MarketEvidenceObservation, BigDecimal> value) {
        return months.stream().map(value).filter(Objects::nonNull).toList();
    }

    /** Change from the oldest to the newest known value, in percent with one decimal; null with fewer than two. */
    private static BigDecimal changePercent(List<BigDecimal> values) {
        if (values.size() < 2 || values.get(0).signum() == 0) return null;
        BigDecimal first = values.get(0);
        BigDecimal last = values.get(values.size() - 1);
        return last.subtract(first).multiply(BigDecimal.valueOf(100)).divide(first, 1, RoundingMode.HALF_UP);
    }

    // ---------------------------------------------------------------- rents (SCRUM-132 rent evidence)

    /**
     * Both rent blocks of a market. {@code from}/{@code to} are null when the caller gave no period: the newest
     * observation is then used whatever its date.
     */
    private RentsDTO rents(MarketGeographyLevel level, String code, LocalDate from, LocalDate to, String rentSource) {
        RentGeographyLevel rentLevel = RentGeographyLevel.valueOf(level.name());
        List<RentEvidenceObservation> rows = rentObservations.findGeography(rentLevel, code, null, null, null, from,
                to, Pageable.unpaged()).getContent();
        RentsDTO rents = new RentsDTO();
        rents.setAsking(rentBlock(RentEvidenceType.ASKING, rows, level, rentSource, from != null));
        rents.setAchieved(rentBlock(RentEvidenceType.ACHIEVED, rows, level, rentSource, from != null));
        return rents;
    }

    /** One rent block: the best observation of the type for all home sizes, with its status. */
    private RentStatisticsDTO rentBlock(RentEvidenceType type, List<RentEvidenceObservation> rows,
            MarketGeographyLevel level, String rentSource, boolean periodGiven) {
        RentStatisticsDTO block = new RentStatisticsDTO();
        String label = type == RentEvidenceType.ASKING ? "asking" : "achieved";
        List<RentEvidenceObservation> ofType = rows.stream().filter(o -> o.getEvidenceType() == type).toList();
        List<RentEvidenceObservation> allSizes = ofType.stream().filter(o -> o.getBedrooms() == null).toList();
        String where = periodGiven ? " for this market and period" : " for this market";

        if (allSizes.isEmpty()) {
            String reason = ofType.isEmpty()
                    ? "No " + label + " rent observation has been imported" + where
                    : "Only per-bedroom " + label + " rents exist" + where + "; they are not combined into one figure";
            if (level != MarketGeographyLevel.STATE) {
                reason += ". Rents imported per census tract are not combined into a county or ZIP figure";
            }
            block.setStatus(MarketPriceStatisticsDTO.STATUS_NO_DATA);
            block.setStatusReason(reason);
            return block;
        }

        List<RentEvidenceObservation> candidates = rentSource == null ? allSizes
                : allSizes.stream().filter(o -> rentSource.equals(o.getSource())).toList();
        if (candidates.isEmpty()) {
            allSizes.stream().map(RentEvidenceObservation::getSource).distinct().sorted()
                    .forEach(block.getOtherSources()::add);
            block.setSource(rentSource);
            block.setStatus(MarketPriceStatisticsDTO.STATUS_NO_DATA);
            block.setStatusReason("No " + label + " rent observation" + where + " from " + rentSource);
            return block;
        }

        // ACTUAL before ESTIMATE, then the newest, then the shortest period, then a published monthly amount
        RentEvidenceObservation chosen = candidates.stream().max(Comparator
                .comparing((RentEvidenceObservation o) -> o.getObservationKind() == RentObservationKind.ACTUAL)
                .thenComparing(RentEvidenceObservation::getPeriodEnd)
                .thenComparing(o -> -ChronoUnit.DAYS.between(o.getPeriodStart(), o.getPeriodEnd()))
                .thenComparing(o -> o.getRentPeriod() == RentPeriod.MONTHLY)
                .thenComparing(RentEvidenceObservation::getSource, Comparator.reverseOrder())).orElseThrow();

        block.setSource(chosen.getSource());
        allSizes.stream().map(RentEvidenceObservation::getSource).filter(s -> !s.equals(chosen.getSource()))
                .distinct().sorted().forEach(block.getOtherSources()::add);
        block.setSourceDataset(chosen.getSourceDataset());
        block.setSourceReleaseDate(chosen.getSourceReleaseDate());
        block.setObservationKind(chosen.getObservationKind().name());
        block.setPeriodStart(chosen.getPeriodStart());
        block.setPeriodEnd(chosen.getPeriodEnd());
        block.setCurrency(chosen.getCurrency());
        block.setRentPeriod(RentPeriod.MONTHLY.name());
        block.setSampleCount(chosen.getSampleCount());

        if (chosen.getSampleCount() != null && chosen.getSampleCount() < MIN_SAMPLE) {
            block.setStatus(MarketPriceStatisticsDTO.STATUS_INSUFFICIENT_DATA);
            block.setStatusReason(chosen.getSampleCount() + " rents in the provider's sample, at least " + MIN_SAMPLE
                    + " are needed");
            return block;
        }

        boolean annual = chosen.getRentPeriod() == RentPeriod.ANNUAL;
        if (annual) block.setConvertedFrom(RentPeriod.ANNUAL.name());
        block.setMedianRent(monthly(chosen.getMedianRent(), annual));
        block.setMedianRentMoe(monthly(chosen.getMedianRentMoe(), annual));
        block.setAverageRent(monthly(chosen.getAverageRent(), annual));
        block.setMedianRentPerSqft(monthly(chosen.getMedianRentPerSqft(), annual));
        block.setStatus(MarketPriceStatisticsDTO.STATUS_AVAILABLE);

        // change against the same provider one year earlier, only for periods of a year or less
        if (chosen.getMedianRent() != null && !chosen.getPeriodEnd().isAfter(chosen.getPeriodStart().plusYears(1))) {
            LocalDate previousStart = chosen.getPeriodStart().minusYears(1);
            LocalDate previousEnd = chosen.getPeriodEnd().minusYears(1);
            rentObservations.findObservation(chosen.getSource(), type, chosen.getGeographyLevel(),
                            chosen.getGeographyCode(), previousStart, previousEnd, chosen.getRentPeriod(), null)
                    .filter(previous -> previous.getMedianRent() != null && previous.getMedianRent().signum() > 0)
                    .ifPresent(previous -> {
                        block.setPreviousMedianRent(monthly(previous.getMedianRent(), annual));
                        block.setPreviousPeriodStart(previousStart);
                        block.setPreviousPeriodEnd(previousEnd);
                        block.setMedianRentChangePercent(changePercent(
                                List.of(previous.getMedianRent(), chosen.getMedianRent())));
                    });
        }
        return block;
    }

    /** An amount per month: unchanged when published monthly, divided by 12 (two decimals) when annual. */
    private static BigDecimal monthly(BigDecimal amount, boolean annual) {
        if (amount == null || !annual) return amount;
        return amount.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP);
    }

    private static String normaliseSource(String source) {
        return source == null || source.isBlank() ? null : source.trim().toUpperCase(Locale.ROOT);
    }
}
