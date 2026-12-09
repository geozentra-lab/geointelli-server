package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO.Count;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO.CountyExposure;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO.Exposure;
import com.geointelli.ai.property.service.dto.RiskContextDTO;
import com.geointelli.ai.property.service.entity.LenderApplication;
import com.geointelli.ai.property.service.entity.LenderApplicationStage;
import com.geointelli.ai.property.service.repository.LenderApplicationRepository;
import com.geointelli.ai.property.service.service.LenderCollateralAnalysisService;
import com.geointelli.ai.property.service.service.LenderCollateralExposureCardService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Calls the collateral analysis for each application in progress, then counts the results. Nothing is calculated
 * again: the LTV, the location and the FEMA values are those of the analysis. Each repository read runs in its own
 * read-only transaction, as in the analysis. An application whose analysis fails (removed meanwhile, or an error) is
 * counted in failedApplications and left out of the other figures, so one application never fails the whole card.
 */
@Slf4j
@Service
public class LenderCollateralExposureCardServiceImpl implements LenderCollateralExposureCardService {

    static final List<LenderApplicationStage> INCLUDED_STAGES = List.of(LenderApplicationStage.DRAFT,
            LenderApplicationStage.SUBMITTED, LenderApplicationStage.UNDER_REVIEW, LenderApplicationStage.APPROVED,
            LenderApplicationStage.FUNDED);

    static final String NOTE = "Sum of the collateral analysis of each application in progress or funded, as of "
            + "generatedAt. Applications without a value or without risk data are counted apart, never as 0 or as "
            + "low risk. The flood zone and the hazard rating are FEMA's own values; GeoZentra adds no score.";

    static final String ALL_FAILED = "No application could be analysed; try again later";

    static final String SFHA_IN = "IN_SPECIAL_FLOOD_HAZARD_AREA";
    static final String SFHA_OUT = "OUTSIDE_SPECIAL_FLOOD_HAZARD_AREA";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final LenderOrganizationService organizations;
    private final LenderApplicationRepository applications;
    private final LenderCollateralAnalysisService analyses;
    private final Clock clock;

    public LenderCollateralExposureCardServiceImpl(LenderOrganizationService organizations,
                                                   LenderApplicationRepository applications,
                                                   LenderCollateralAnalysisService analyses,
                                                   @Qualifier("lenderDashboardClock") Clock clock) {
        this.organizations = organizations;
        this.applications = applications;
        this.analyses = analyses;
        this.clock = clock;
    }

    /** {@inheritDoc} */
    @Override
    public LenderCollateralExposureCardDTO getCard(Long actor, Long organizationId) {
        // Membership first: a foreign organization is the same 404 as a missing one
        organizations.requireAccess(actor, organizationId, false);

        // The organization's applications in progress, most recent first
        long total = applications.countByOrganizationIdAndStageIn(organizationId, INCLUDED_STAGES);
        List<LenderApplication> recent = applications.findByOrganizationIdAndStageIn(organizationId,
                INCLUDED_STAGES, PageRequest.of(0, LenderCollateralExposureCardDTO.MAX_APPLICATIONS,
                        Sort.by(Sort.Direction.DESC, "id")));

        // Collateral counters
        long withLtv = 0;
        long withLimitedLtv = 0;
        long withoutLtv = 0;
        BigDecimal loanWithLtv = BigDecimal.ZERO;
        BigDecimal valueWithLtv = BigDecimal.ZERO;
        Map<String, Long> ltvBands = counter("UP_TO_60", "60_TO_80", "80_TO_100", "OVER_100");
        Map<String, Long> missingValuation = counter(LenderCollateralAnalysisDTO.NO_COLLATERAL_PROPERTY,
                LenderCollateralAnalysisDTO.COLLATERAL_PROPERTY_NOT_FOUND,
                LenderCollateralAnalysisDTO.VALUATION_UNAVAILABLE, LenderCollateralAnalysisDTO.INVALID_VALUATION);

        // Geography and risk counters
        Map<List<String>, CountyExposure> byCounty = new LinkedHashMap<>();
        Map<String, Long> riskCoverage = counter(LenderCollateralAnalysisDTO.GEOGRAPHY_AVAILABLE,
                LenderCollateralAnalysisDTO.GEOGRAPHY_PARTIAL, LenderCollateralAnalysisDTO.GEOGRAPHY_NO_COVERAGE,
                LenderCollateralAnalysisDTO.GEOGRAPHY_UNAVAILABLE);
        Map<String, Long> missingCoverage = counter(LenderCollateralAnalysisDTO.SECTION_FLOOD,
                LenderCollateralAnalysisDTO.SECTION_HAZARDS, LenderCollateralAnalysisDTO.SECTION_STORMS);
        Map<String, Exposure> flood = exposures(SFHA_IN, SFHA_OUT, LenderCollateralExposureCardDTO.UNKNOWN);
        Map<String, Exposure> hazardRating = exposures("Very High", "Relatively High", "Relatively Moderate",
                "Relatively Low", "Very Low", LenderCollateralExposureCardDTO.UNKNOWN);

        int failed = 0;
        for (LenderApplication application : recent) {
            // Reuse: the same analysis as GET /api/lender/applications/{id}/collateral-analysis
            LenderCollateralAnalysisDTO analysis;
            try {
                analysis = analyses.analyze(actor, organizationId, application.getId());
            } catch (RuntimeException e) {
                // Removed while the card was built (404), or an error: counted apart, never in the other figures
                failed++;
                log.warn("Collateral analysis of application {} of organization {} failed for the exposure card",
                        application.getId(), organizationId, e);
                continue;
            }
            BigDecimal loan = analysis.loanAmount();

            // Collateral and LTV
            LenderCollateralAnalysisDTO.Ltv ltv = analysis.ltv();
            if (LenderCollateralAnalysisDTO.LTV_UNAVAILABLE.equals(ltv.status())) {
                withoutLtv++;
                add(missingValuation, ltv.reasons().isEmpty()
                        ? LenderCollateralExposureCardDTO.UNKNOWN : ltv.reasons().get(0));
            } else {
                if (LenderCollateralAnalysisDTO.LTV_LIMITED.equals(ltv.status())) {
                    withLimitedLtv++;
                } else {
                    withLtv++;
                }
                loanWithLtv = loanWithLtv.add(loan);
                valueWithLtv = valueWithLtv.add(analysis.collateral().value());
                add(ltvBands, band(ltv.percent()));
            }

            // Geography: county, risk coverage and missing sections
            LenderCollateralAnalysisDTO.Geography geography = analysis.geography();
            LenderCollateralAnalysisDTO.Location location = geography.location();
            String state = location == null ? null : location.state();
            String county = location == null ? null : location.county();
            byCounty.merge(Arrays.asList(state, county), new CountyExposure(state, county, 1, loan),
                    (a, b) -> new CountyExposure(state, county, a.applications() + 1, a.loanAmount().add(loan)));
            add(riskCoverage, geography.status());
            geography.missingCoverage().forEach(section -> add(missingCoverage, section));

            // Risk values as published by FEMA; anything missing is UNKNOWN
            RiskContextDTO risk = geography.riskContext();
            Boolean sfha = risk == null || risk.getFlood() == null ? null : risk.getFlood().getSpecialFloodHazardArea();
            addExposure(flood, sfha == null ? LenderCollateralExposureCardDTO.UNKNOWN : sfha ? SFHA_IN : SFHA_OUT,
                    loan);
            String rating = risk == null || risk.getHazards() == null ? null : risk.getHazards().getOverallRating();
            addExposure(hazardRating, rating == null ? LenderCollateralExposureCardDTO.UNKNOWN : rating, loan);
        }

        // LTV of all the applications with a value together; null when there is none, never 0
        BigDecimal aggregateLtv = valueWithLtv.signum() > 0
                ? loanWithLtv.multiply(HUNDRED).divide(valueWithLtv, 2, RoundingMode.HALF_UP) : null;

        List<CountyExposure> counties = new ArrayList<>(byCounty.values());
        counties.sort(Comparator.comparing(CountyExposure::loanAmount).reversed());

        int analyzed = recent.size() - failed;
        String status;
        String error = null;
        if (total == 0) {
            status = LenderCollateralExposureCardDTO.STATUS_EMPTY;
        } else if (analyzed == 0 && failed > 0) {
            status = LenderCollateralExposureCardDTO.STATUS_ERROR;
            error = ALL_FAILED;
        } else {
            status = LenderCollateralExposureCardDTO.STATUS_OK;
        }
        return new LenderCollateralExposureCardDTO(organizationId, status, error, clock.instant(), INCLUDED_STAGES,
                total, analyzed, failed, total > recent.size(), "USD",
                new LenderCollateralExposureCardDTO.Collateral(withLtv, withLimitedLtv, withoutLtv, loanWithLtv,
                        valueWithLtv, aggregateLtv, counts(ltvBands), counts(missingValuation)),
                new LenderCollateralExposureCardDTO.Geography(List.copyOf(counties), counts(riskCoverage),
                        counts(missingCoverage)),
                new LenderCollateralExposureCardDTO.RiskSummary(List.copyOf(flood.values()),
                        List.copyOf(hazardRating.values())),
                NOTE, LenderCollateralAnalysisDTO.DISCLAIMER);
    }

    /** LTV band of a percent: up to 60, over 60 up to 80, over 80 up to 100, over 100. */
    private static String band(BigDecimal percent) {
        if (percent.compareTo(BigDecimal.valueOf(60)) <= 0) {
            return "UP_TO_60";
        }
        if (percent.compareTo(BigDecimal.valueOf(80)) <= 0) {
            return "60_TO_80";
        }
        if (percent.compareTo(HUNDRED) <= 0) {
            return "80_TO_100";
        }
        return "OVER_100";
    }

    /** Counter with every value listed in order, starting at 0. */
    private static Map<String, Long> counter(String... values) {
        Map<String, Long> map = new LinkedHashMap<>();
        for (String value : values) {
            map.put(value, 0L);
        }
        return map;
    }

    /** Adds 1 to a value; a value not listed is added at the end. */
    private static void add(Map<String, Long> counter, String value) {
        counter.merge(value, 1L, Long::sum);
    }

    private static List<Count> counts(Map<String, Long> counter) {
        return counter.entrySet().stream().map(e -> new Count(e.getKey(), e.getValue())).toList();
    }

    /** Exposure counter with every value listed in order, starting at 0 applications and 0 USD. */
    private static Map<String, Exposure> exposures(String... values) {
        Map<String, Exposure> map = new LinkedHashMap<>();
        for (String value : values) {
            map.put(value, new Exposure(value, 0, BigDecimal.ZERO));
        }
        return map;
    }

    /** Adds one application and its loan amount to a value; a value not listed is added at the end. */
    private static void addExposure(Map<String, Exposure> exposures, String value, BigDecimal loan) {
        Exposure current = exposures.getOrDefault(value, new Exposure(value, 0, BigDecimal.ZERO));
        exposures.put(value, new Exposure(value, current.applications() + 1, current.loanAmount().add(loan)));
    }
}
