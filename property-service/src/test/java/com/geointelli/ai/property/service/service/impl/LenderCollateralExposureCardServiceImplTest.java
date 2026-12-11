package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO.Collateral;
import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO.Geography;
import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO.Location;
import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO.Ltv;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO.Count;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO.CountyExposure;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO.Exposure;
import com.geointelli.ai.property.service.dto.RiskContextDTO;
import com.geointelli.ai.property.service.entity.LenderApplication;
import com.geointelli.ai.property.service.repository.LenderApplicationRepository;
import com.geointelli.ai.property.service.service.LenderCollateralAnalysisService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Counting rules of the collateral exposure card (SCRUM-115) with the organization, the applications and the
 * collateral analysis of each application mocked: the card only adds up the analyses, discloses what is missing and
 * never fails because of one application.
 */
class LenderCollateralExposureCardServiceImplTest {

    private static final Long ACTOR = 7L;
    private static final Long ORG = 42L;
    private static final Instant NOW = Instant.parse("2026-12-02T10:00:00Z");
    private static final Location MIAMI = new Location("0141340001010", "1234 NW 5 AVE", "MIAMI", "33136",
            "Miami-Dade", "FL");
    private static final Location FORT_LAUDERDALE = new Location("504203010010", "100 SE 1 ST", "FORT LAUDERDALE",
            "33301", "Broward", "FL");

    private final LenderOrganizationService organizations = mock(LenderOrganizationService.class);
    private final LenderApplicationRepository applications = mock(LenderApplicationRepository.class);
    private final LenderCollateralAnalysisService analyses = mock(LenderCollateralAnalysisService.class);
    private final LenderCollateralExposureCardServiceImpl service = new LenderCollateralExposureCardServiceImpl(
            organizations, applications, analyses, Clock.fixed(NOW, ZoneOffset.UTC));

    /** The organization has these applications in the included stages, most recent first. */
    private void givenApplications(long total, Long... ids) {
        List<LenderApplication> list = new ArrayList<>();
        for (Long id : ids) {
            LenderApplication application = new LenderApplication();
            application.setId(id);
            application.setOrganizationId(ORG);
            list.add(application);
        }
        when(applications.countByOrganizationIdAndStageIn(ORG, LenderCollateralExposureCardServiceImpl.INCLUDED_STAGES))
                .thenReturn(total);
        when(applications.findByOrganizationIdAndStageIn(eq(ORG),
                eq(LenderCollateralExposureCardServiceImpl.INCLUDED_STAGES), any(Pageable.class))).thenReturn(list);
    }

    /** An analysis with an LTV (AVAILABLE or LIMITED) from the given value. */
    private static LenderCollateralAnalysisDTO withLtv(long id, String status, String loan, String value,
                                                       String percent, Geography geography) {
        Collateral collateral = new Collateral(LenderCollateralAnalysisDTO.LTV_LIMITED.equals(status)
                ? "limited" : "supported", new BigDecimal(value), null, null, "high", null, "v3", List.of());
        return new LenderCollateralAnalysisDTO(id, ORG, 100 + id, "USD", new BigDecimal(loan),
                LenderCollateralAnalysisDTO.BASIS_REQUESTED, collateral,
                new Ltv(status, new BigDecimal(percent), List.of()), geography, LenderCollateralAnalysisDTO.DISCLAIMER);
    }

    /** An analysis without an LTV, for one reason. */
    private static LenderCollateralAnalysisDTO withoutLtv(long id, String loan, String reason, Geography geography) {
        return new LenderCollateralAnalysisDTO(id, ORG, null, "USD", new BigDecimal(loan),
                LenderCollateralAnalysisDTO.BASIS_REQUESTED, null,
                new Ltv(LenderCollateralAnalysisDTO.LTV_UNAVAILABLE, null, List.of(reason)), geography,
                LenderCollateralAnalysisDTO.DISCLAIMER);
    }

    /** A geography with a location and the FEMA values of its risk context; null values are missing. */
    private static Geography geography(String status, Location location, List<String> missing, Boolean sfha,
                                       String rating) {
        RiskContextDTO risk = new RiskContextDTO();
        if (sfha != null) {
            RiskContextDTO.FloodZoneDTO flood = new RiskContextDTO.FloodZoneDTO();
            flood.setSpecialFloodHazardArea(sfha);
            risk.setFlood(flood);
        }
        if (rating != null) {
            RiskContextDTO.HazardRatingsDTO hazards = new RiskContextDTO.HazardRatingsDTO();
            hazards.setOverallRating(rating);
            risk.setHazards(hazards);
        }
        return new Geography(status, List.of(), location, List.of(), missing, risk);
    }

    private static Geography available(Location location, Boolean sfha, String rating) {
        return geography(LenderCollateralAnalysisDTO.GEOGRAPHY_AVAILABLE, location, List.of(), sfha, rating);
    }

    private void givenAnalysis(LenderCollateralAnalysisDTO analysis) {
        when(analyses.analyze(ACTOR, ORG, analysis.applicationId())).thenReturn(analysis);
    }

    private static long count(List<Count> counts, String value) {
        return counts.stream().filter(c -> c.value().equals(value)).findFirst().orElseThrow().count();
    }

    private static Exposure exposure(List<Exposure> exposures, String value) {
        return exposures.stream().filter(e -> e.value().equals(value)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("When the user is not a member, then the 404 of requireAccess and no application is read")
    void whenNotMember_thenNotFoundWithoutReading() {
        doThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Organization not found"))
                .when(organizations).requireAccess(ACTOR, ORG, false);

        assertThatThrownBy(() -> service.getCard(ACTOR, ORG))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(applications, analyses);
    }

    @Test
    @DisplayName("When there is no application in progress, then EMPTY, every count 0 and no aggregate LTV")
    void whenNoApplication_thenEmpty() {
        givenApplications(0);

        LenderCollateralExposureCardDTO card = service.getCard(ACTOR, ORG);

        assertThat(card.status()).isEqualTo(LenderCollateralExposureCardDTO.STATUS_EMPTY);
        assertThat(card.error()).isNull();
        assertThat(card.organizationId()).isEqualTo(ORG);
        assertThat(card.generatedAt()).isEqualTo(NOW);
        assertThat(card.totalApplications()).isZero();
        assertThat(card.analyzedApplications()).isZero();
        assertThat(card.failedApplications()).isZero();
        assertThat(card.truncated()).isFalse();
        assertThat(card.collateral().aggregateLtvPercent()).isNull();
        assertThat(card.collateral().loanAmountWithLtv()).isEqualByComparingTo("0");
        assertThat(card.collateral().ltvBands()).extracting(Count::value)
                .containsExactly("UP_TO_60", "60_TO_80", "80_TO_100", "OVER_100");
        assertThat(card.collateral().ltvBands()).allMatch(c -> c.count() == 0);
        assertThat(card.collateral().missingValuation()).allMatch(c -> c.count() == 0);
        assertThat(card.geography().byCounty()).isEmpty();
        assertThat(card.geography().riskCoverage()).allMatch(c -> c.count() == 0);
        assertThat(card.riskSummary().flood()).extracting(Exposure::value).containsExactly(
                LenderCollateralExposureCardServiceImpl.SFHA_IN, LenderCollateralExposureCardServiceImpl.SFHA_OUT,
                LenderCollateralExposureCardDTO.UNKNOWN);
        assertThat(card.riskSummary().hazardRating()).allMatch(e -> e.applications() == 0);
        assertThat(card.disclaimer()).isEqualTo(LenderCollateralAnalysisDTO.DISCLAIMER);
        verify(applications).countByOrganizationIdAndStageIn(ORG, LenderCollateralExposureCardServiceImpl.INCLUDED_STAGES);
        verifyNoInteractions(analyses);
    }

    @Test
    @DisplayName("When some applications have an LTV, then the totals and the aggregate LTV cover only those")
    void whenMixedLtv_thenTotalsOfApplicationsWithLtv() {
        givenApplications(4, 4L, 3L, 2L, 1L);
        givenAnalysis(withLtv(4, LenderCollateralAnalysisDTO.LTV_AVAILABLE, "300000.00", "400000.00", "75.00",
                available(MIAMI, true, "Relatively High")));
        givenAnalysis(withLtv(3, LenderCollateralAnalysisDTO.LTV_LIMITED, "500000.00", "450000.00", "111.11",
                available(FORT_LAUDERDALE, false, "Very Low")));
        givenAnalysis(withLtv(2, LenderCollateralAnalysisDTO.LTV_AVAILABLE, "200000.00", "350000.00", "57.14",
                available(MIAMI, false, "Very Low")));
        givenAnalysis(withoutLtv(1, "150000.00", LenderCollateralAnalysisDTO.NO_COLLATERAL_PROPERTY,
                Geography.unavailable(LenderCollateralAnalysisDTO.NO_COLLATERAL_PROPERTY, null)));

        LenderCollateralExposureCardDTO card = service.getCard(ACTOR, ORG);

        assertThat(card.status()).isEqualTo(LenderCollateralExposureCardDTO.STATUS_OK);
        assertThat(card.analyzedApplications()).isEqualTo(4);
        assertThat(card.failedApplications()).isZero();
        LenderCollateralExposureCardDTO.Collateral collateral = card.collateral();
        assertThat(collateral.applicationsWithLtv()).isEqualTo(2);
        assertThat(collateral.applicationsWithLimitedLtv()).isEqualTo(1);
        assertThat(collateral.applicationsWithoutLtv()).isEqualTo(1);
        // The application without an LTV is in neither total
        assertThat(collateral.loanAmountWithLtv()).isEqualByComparingTo("1000000.00");
        assertThat(collateral.collateralValueWithLtv()).isEqualByComparingTo("1200000.00");
        assertThat(collateral.aggregateLtvPercent()).isEqualByComparingTo("83.33");
        assertThat(count(collateral.ltvBands(), "UP_TO_60")).isEqualTo(1);
        assertThat(count(collateral.ltvBands(), "60_TO_80")).isEqualTo(1);
        assertThat(count(collateral.ltvBands(), "80_TO_100")).isZero();
        assertThat(count(collateral.ltvBands(), "OVER_100")).isEqualTo(1);
        assertThat(count(collateral.missingValuation(), LenderCollateralAnalysisDTO.NO_COLLATERAL_PROPERTY))
                .isEqualTo(1);
        assertThat(count(collateral.missingValuation(), LenderCollateralAnalysisDTO.VALUATION_UNAVAILABLE)).isZero();
    }

    @Test
    @DisplayName("When an LTV is exactly 60, 80 or 100, then it is in the lower band; just above, in the next")
    void whenLtvOnBoundary_thenLowerBand() {
        givenApplications(6, 6L, 5L, 4L, 3L, 2L, 1L);
        String[] percents = {"60.00", "60.01", "80.00", "80.01", "100.00", "100.01"};
        for (int i = 0; i < percents.length; i++) {
            givenAnalysis(withLtv(6 - i, LenderCollateralAnalysisDTO.LTV_AVAILABLE, "100000.00", "100000.00",
                    percents[i], available(MIAMI, false, "Very Low")));
        }

        LenderCollateralExposureCardDTO card = service.getCard(ACTOR, ORG);

        assertThat(card.collateral().ltvBands()).extracting(Count::count).containsExactly(1L, 2L, 2L, 1L);
    }

    @Test
    @DisplayName("When the analyses have locations and FEMA values, then they are counted as published, "
            + "missing ones as UNKNOWN or a null county, never as low risk")
    void whenGeography_thenCountedAsPublished() {
        givenApplications(5, 5L, 4L, 3L, 2L, 1L);
        givenAnalysis(withLtv(5, LenderCollateralAnalysisDTO.LTV_AVAILABLE, "300000.00", "400000.00", "75.00",
                available(MIAMI, true, "Relatively High")));
        givenAnalysis(withLtv(4, LenderCollateralAnalysisDTO.LTV_AVAILABLE, "200000.00", "400000.00", "50.00",
                geography(LenderCollateralAnalysisDTO.GEOGRAPHY_PARTIAL, MIAMI,
                        List.of(LenderCollateralAnalysisDTO.SECTION_FLOOD), null, "Very Low")));
        givenAnalysis(withLtv(3, LenderCollateralAnalysisDTO.LTV_AVAILABLE, "600000.00", "800000.00", "75.00",
                available(FORT_LAUDERDALE, false, "Extreme")));
        givenAnalysis(withLtv(2, LenderCollateralAnalysisDTO.LTV_AVAILABLE, "100000.00", "200000.00", "50.00",
                geography(LenderCollateralAnalysisDTO.GEOGRAPHY_NO_COVERAGE, FORT_LAUDERDALE,
                        List.of(LenderCollateralAnalysisDTO.SECTION_FLOOD, LenderCollateralAnalysisDTO.SECTION_HAZARDS),
                        null, null)));
        givenAnalysis(withoutLtv(1, "150000.00", LenderCollateralAnalysisDTO.COLLATERAL_PROPERTY_NOT_FOUND,
                Geography.unavailable(LenderCollateralAnalysisDTO.COLLATERAL_PROPERTY_NOT_FOUND, null)));

        LenderCollateralExposureCardDTO card = service.getCard(ACTOR, ORG);

        // Most loan amount first; the unknown location is its own line
        assertThat(card.geography().byCounty()).containsExactly(
                new CountyExposure("FL", "Broward", 2, new BigDecimal("700000.00")),
                new CountyExposure("FL", "Miami-Dade", 2, new BigDecimal("500000.00")),
                new CountyExposure(null, null, 1, new BigDecimal("150000.00")));
        assertThat(card.geography().riskCoverage()).extracting(Count::count).containsExactly(2L, 1L, 1L, 1L);
        assertThat(card.geography().missingCoverage()).extracting(Count::count).containsExactly(2L, 1L, 0L);

        List<Exposure> flood = card.riskSummary().flood();
        assertThat(exposure(flood, LenderCollateralExposureCardServiceImpl.SFHA_IN))
                .isEqualTo(new Exposure(LenderCollateralExposureCardServiceImpl.SFHA_IN, 1, new BigDecimal("300000.00")));
        assertThat(exposure(flood, LenderCollateralExposureCardServiceImpl.SFHA_OUT).applications()).isEqualTo(1);
        assertThat(exposure(flood, LenderCollateralExposureCardDTO.UNKNOWN).applications()).isEqualTo(3);
        assertThat(exposure(flood, LenderCollateralExposureCardDTO.UNKNOWN).loanAmount())
                .isEqualByComparingTo("450000.00");

        // FEMA's listed ratings in their order, then UNKNOWN, then a value not listed at the end
        List<Exposure> rating = card.riskSummary().hazardRating();
        assertThat(rating).extracting(Exposure::value).containsExactly("Very High", "Relatively High",
                "Relatively Moderate", "Relatively Low", "Very Low", LenderCollateralExposureCardDTO.UNKNOWN, "Extreme");
        assertThat(rating).extracting(Exposure::applications).containsExactly(0L, 1L, 0L, 0L, 1L, 2L, 1L);
    }

    @Test
    @DisplayName("When there are more than 200 applications, then the 200 most recent are analysed and truncated")
    void whenMoreThanLimit_thenMostRecentAndTruncated() {
        Long[] ids = LongStream.rangeClosed(1, 200).map(i -> 301 - i).boxed().toArray(Long[]::new);
        givenApplications(250, ids);
        when(analyses.analyze(eq(ACTOR), eq(ORG), anyLong())).thenAnswer(call -> withLtv(call.getArgument(2),
                LenderCollateralAnalysisDTO.LTV_AVAILABLE, "100000.00", "200000.00", "50.00",
                available(MIAMI, false, "Very Low")));

        LenderCollateralExposureCardDTO card = service.getCard(ACTOR, ORG);

        assertThat(card.totalApplications()).isEqualTo(250);
        assertThat(card.analyzedApplications()).isEqualTo(LenderCollateralExposureCardDTO.MAX_APPLICATIONS);
        assertThat(card.truncated()).isTrue();
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(applications).findByOrganizationIdAndStageIn(eq(ORG),
                eq(LenderCollateralExposureCardServiceImpl.INCLUDED_STAGES), page.capture());
        assertThat(page.getValue().getPageNumber()).isZero();
        assertThat(page.getValue().getPageSize()).isEqualTo(LenderCollateralExposureCardDTO.MAX_APPLICATIONS);
        assertThat(page.getValue().getSort().getOrderFor("id").getDirection()).isEqualTo(Sort.Direction.DESC);
    }

    @Test
    @DisplayName("When one analysis fails (removed meanwhile or an error), then it is counted apart and the others "
            + "are still counted")
    void whenOneAnalysisFails_thenCountedApart() {
        givenApplications(3, 3L, 2L, 1L);
        givenAnalysis(withLtv(3, LenderCollateralAnalysisDTO.LTV_AVAILABLE, "300000.00", "400000.00", "75.00",
                available(MIAMI, true, "Relatively High")));
        when(analyses.analyze(ACTOR, ORG, 2L))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND, "Application not found"));
        when(analyses.analyze(ACTOR, ORG, 1L))
                .thenThrow(new DataAccessResourceFailureException("valuation unreadable"));

        LenderCollateralExposureCardDTO card = service.getCard(ACTOR, ORG);

        assertThat(card.status()).isEqualTo(LenderCollateralExposureCardDTO.STATUS_OK);
        assertThat(card.error()).isNull();
        assertThat(card.totalApplications()).isEqualTo(3);
        assertThat(card.analyzedApplications()).isEqualTo(1);
        assertThat(card.failedApplications()).isEqualTo(2);
        // The failed applications are in no other figure
        assertThat(card.collateral().applicationsWithLtv()).isEqualTo(1);
        assertThat(card.collateral().applicationsWithoutLtv()).isZero();
        assertThat(card.collateral().loanAmountWithLtv()).isEqualByComparingTo("300000.00");
        assertThat(card.geography().byCounty()).containsExactly(
                new CountyExposure("FL", "Miami-Dade", 1, new BigDecimal("300000.00")));
        assertThat(exposure(card.riskSummary().flood(), LenderCollateralExposureCardDTO.UNKNOWN).applications())
                .isZero();
    }

    @Test
    @DisplayName("When every analysis fails, then ERROR with a reason and every count 0")
    void whenEveryAnalysisFails_thenError() {
        givenApplications(2, 2L, 1L);
        when(analyses.analyze(eq(ACTOR), eq(ORG), anyLong()))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        LenderCollateralExposureCardDTO card = service.getCard(ACTOR, ORG);

        assertThat(card.status()).isEqualTo(LenderCollateralExposureCardDTO.STATUS_ERROR);
        assertThat(card.error()).isEqualTo(LenderCollateralExposureCardServiceImpl.ALL_FAILED);
        assertThat(card.totalApplications()).isEqualTo(2);
        assertThat(card.analyzedApplications()).isZero();
        assertThat(card.failedApplications()).isEqualTo(2);
        assertThat(card.collateral().aggregateLtvPercent()).isNull();
        assertThat(card.geography().byCounty()).isEmpty();
        assertThat(card.disclaimer()).isEqualTo(LenderCollateralAnalysisDTO.DISCLAIMER);
    }
}
