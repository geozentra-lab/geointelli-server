package com.geointelli.ai.property.service.service.impl;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.BlockDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.ListingStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO.SalesStatisticsDTO;
import com.geointelli.ai.property.service.entity.MarketEvidenceObservation;
import com.geointelli.ai.property.service.entity.MarketEvidenceType;
import com.geointelli.ai.property.service.entity.MarketGeographyLevel;
import com.geointelli.ai.property.service.entity.MarketObservationKind;
import com.geointelli.ai.property.service.repository.MarketEvidenceObservationRepository;
import com.geointelli.ai.property.service.service.MarketPriceStatisticsService;
import lombok.RequiredArgsConstructor;

/**
 * Computes the price section of a market summary from the market evidence observations (SCRUM-134). The
 * observations of the period are read once and split by evidence type; each block keeps one provider and only
 * its ACTUAL observations, one per month. Figures are taken from the provider's monthly values as they are:
 * nothing is estimated, and sale and asking values are never combined.
 */
@Service
@RequiredArgsConstructor
public class MarketPriceStatisticsServiceImpl implements MarketPriceStatisticsService {

    private final MarketEvidenceObservationRepository observations;

    @Override
    @Transactional(readOnly = true)
    public MarketPriceStatisticsDTO getPriceStatistics(MarketGeographyLevel level, String code, LocalDate from,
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

        MarketPriceStatisticsDTO result = new MarketPriceStatisticsDTO();
        result.setGeographyLevel(level);
        result.setGeographyCode(normalisedCode);

        // default period: the 12 calendar months ending with the newest month that has actual data
        if (from == null) {
            result.setDefaultPeriod(true);
            Optional<LocalDate> latest = observations.findLatestPeriodEnd(level, normalisedCode,
                    MarketObservationKind.ACTUAL);
            if (latest.isEmpty()) {
                String reason = "No actual market evidence has been imported for this market (estimates are not used)";
                result.setSales(noData(new SalesStatisticsDTO(), reason));
                result.setListings(noData(new ListingStatisticsDTO(), reason));
                return result;
            }
            to = latest.get();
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

    /** Recorded sales block: the sample is the number of sales over the months used. */
    private SalesStatisticsDTO sales(List<MarketEvidenceObservation> rows, String source) {
        SalesStatisticsDTO block = new SalesStatisticsDTO();
        List<MarketEvidenceObservation> months = selectMonths(block, rows, source, "SALE");
        if (months.isEmpty()) return block;

        Integer saleCount = sum(months, MarketEvidenceObservation::getSaleCount);
        block.setSaleCount(saleCount);
        if (!checkSample(block, saleCount, "recorded sales")) return block;

        MarketEvidenceObservation newest = months.get(months.size() - 1);
        List<BigDecimal> medians = values(months, MarketEvidenceObservation::getMedianSalePrice);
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

        List<BigDecimal> medians = values(months, MarketEvidenceObservation::getMedianAskingPrice);
        block.setLatestMedianAskingPrice(newest.getMedianAskingPrice());
        block.setLatestMedianAskingPricePerSqft(newest.getMedianAskingPricePerSqft());
        block.setLowestMonthlyMedianAskingPrice(medians.stream().min(Comparator.naturalOrder()).orElse(null));
        block.setHighestMonthlyMedianAskingPrice(medians.stream().max(Comparator.naturalOrder()).orElse(null));
        block.setMedianAskingPriceChangePercent(changePercent(medians));
        block.setLatestMedianDaysOnMarket(newest.getMedianDaysOnMarket());
        return block;
    }

    /**
     * Chooses the provider of a block and returns its actual observations, one per month, oldest first. Fills
     * the provenance fields of the block; sets NO_DATA and returns an empty list when nothing is usable.
     */
    private List<MarketEvidenceObservation> selectMonths(BlockDTO block, List<MarketEvidenceObservation> rows,
            String source, String typeLabel) {
        // months per provider, actual observations only; one row per month (the shortest period wins)
        Map<String, TreeMap<LocalDate, MarketEvidenceObservation>> bySource = new LinkedHashMap<>();
        for (MarketEvidenceObservation o : rows) {
            if (o.getObservationKind() != MarketObservationKind.ACTUAL) continue;
            bySource.computeIfAbsent(o.getSource(), s -> new TreeMap<>()).putIfAbsent(o.getPeriodStart(), o);
        }

        String chosen = source != null ? source : bySource.entrySet().stream()
                .max(Comparator.<Map.Entry<String, TreeMap<LocalDate, MarketEvidenceObservation>>>comparingInt(
                        e -> e.getValue().size()).thenComparing(Map.Entry::getKey, Comparator.reverseOrder()))
                .map(Map.Entry::getKey).orElse(null);

        final String provider = chosen;
        block.setEstimatesExcluded((int) rows.stream()
                .filter(o -> o.getObservationKind() == MarketObservationKind.ESTIMATE)
                .filter(o -> provider == null || provider.equals(o.getSource())).count());
        bySource.keySet().stream().filter(s -> !s.equals(provider)).sorted().forEach(block.getOtherSources()::add);

        List<MarketEvidenceObservation> months = provider == null || !bySource.containsKey(provider)
                ? List.of() : new ArrayList<>(bySource.get(provider).values());
        if (months.isEmpty()) {
            block.setSource(provider);
            noData(block, "No actual " + typeLabel + " observation for this market and period"
                    + (source != null ? " from " + source : ""));
            return months;
        }

        block.setSource(provider);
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
}
