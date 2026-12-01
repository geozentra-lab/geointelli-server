package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO.Geography;
import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO.RiskSource;
import com.geointelli.ai.property.service.dto.RiskContextDTO;
import com.geointelli.ai.property.service.exception.PropertyNotFoundException;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository.CollateralLocationView;
import com.geointelli.ai.property.service.service.PropertyRiskContextService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import java.time.LocalDate;
import java.util.Optional;

import static com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO.*;
import static com.geointelli.ai.property.service.dto.RiskContextDTO.STATUS_AVAILABLE;
import static com.geointelli.ai.property.service.dto.RiskContextDTO.STATUS_NO_COVERAGE;
import static com.geointelli.ai.property.service.dto.RiskContextDTO.STATUS_NO_DATA;
import static com.geointelli.ai.property.service.dto.RiskContextDTO.STATUS_UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

/** Geography section of the collateral analysis (SCRUM-181) with the location query and the risk context mocked. */
class LenderCollateralGeographyServiceImplTest {

    private static final Long PROPERTY = 100L;
    private static final LocalDate FLOOD_DATE = LocalDate.of(2026, 11, 14);
    private static final LocalDate NRI_DATE = LocalDate.of(2026, 11, 11);
    private static final LocalDate STORM_DATE = LocalDate.of(2026, 11, 12);

    private final PropertyRepository properties = mock(PropertyRepository.class);
    private final PropertyRiskContextService riskContexts = mock(PropertyRiskContextService.class);
    private final LenderCollateralGeographyServiceImpl service =
            new LenderCollateralGeographyServiceImpl(properties, riskContexts);

    private void located() {
        CollateralLocationView view = mock(CollateralLocationView.class);
        when(view.getFolio()).thenReturn("0141340001010");
        when(view.getAddress()).thenReturn("1234 NW 5 AVE");
        when(view.getCity()).thenReturn("MIAMI");
        when(view.getZip()).thenReturn("33136");
        when(view.getCountyName()).thenReturn("Miami-Dade");
        when(view.getStateCode()).thenReturn("FL");
        when(properties.findCollateralLocation(PROPERTY)).thenReturn(Optional.of(view));
    }

    /** A risk context read at the parcel point, each section with the given status (null leaves it out). */
    private static RiskContextDTO risk(String flood, String hazards, String storms) {
        RiskContextDTO risk = new RiskContextDTO();
        risk.setPropertyId(PROPERTY);
        risk.setStatus(STATUS_AVAILABLE);
        if (flood != null) {
            RiskContextDTO.FloodZoneDTO section = new RiskContextDTO.FloodZoneDTO();
            section.setSource(RiskContextDTO.SOURCE_FLOOD);
            section.setStatus(flood);
            section.setDataAsOf(FLOOD_DATE);
            risk.setFlood(section);
        }
        if (hazards != null) {
            RiskContextDTO.HazardRatingsDTO section = new RiskContextDTO.HazardRatingsDTO();
            section.setSource(RiskContextDTO.SOURCE_HAZARDS);
            section.setStatus(hazards);
            section.setDataAsOf(NRI_DATE);
            risk.setHazards(section);
        }
        if (storms != null) {
            RiskContextDTO.StormHistoryDTO section = new RiskContextDTO.StormHistoryDTO();
            section.setSource(RiskContextDTO.SOURCE_STORMS);
            section.setStatus(storms);
            section.setDataAsOf(STORM_DATE);
            risk.setStorms(section);
        }
        return risk;
    }

    @Test
    void everySourceWithEvidenceIsAvailableWithLocationSourcesAndDates() {
        located();
        RiskContextDTO risk = risk(STATUS_AVAILABLE, STATUS_AVAILABLE, STATUS_AVAILABLE);
        when(riskContexts.getRiskContext(PROPERTY)).thenReturn(risk);

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_AVAILABLE);
        assertThat(geography.reasons()).isEmpty();
        assertThat(geography.missingCoverage()).isEmpty();
        assertThat(geography.location().folio()).isEqualTo("0141340001010");
        assertThat(geography.location().address()).isEqualTo("1234 NW 5 AVE");
        assertThat(geography.location().city()).isEqualTo("MIAMI");
        assertThat(geography.location().zip()).isEqualTo("33136");
        assertThat(geography.location().county()).isEqualTo("Miami-Dade");
        assertThat(geography.location().state()).isEqualTo("FL");
        assertThat(geography.sources()).extracting(RiskSource::section)
                .containsExactly(SECTION_FLOOD, SECTION_HAZARDS, SECTION_STORMS);
        assertThat(geography.sources()).extracting(RiskSource::source).containsExactly(RiskContextDTO.SOURCE_FLOOD,
                RiskContextDTO.SOURCE_HAZARDS, RiskContextDTO.SOURCE_STORMS);
        assertThat(geography.sources()).extracting(RiskSource::dataAsOf)
                .containsExactly(FLOOD_DATE, NRI_DATE, STORM_DATE);
        assertThat(geography.riskContext()).isSameAs(risk);
    }

    @Test
    void noDataIsEvidenceNotMissingCoverage() {
        located();
        when(riskContexts.getRiskContext(PROPERTY)).thenReturn(risk(STATUS_NO_DATA, STATUS_AVAILABLE, STATUS_NO_DATA));

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_AVAILABLE);
        assertThat(geography.missingCoverage()).isEmpty();
    }

    @Test
    void sourceNotLoadedForTheLocationGivesPartial() {
        located();
        when(riskContexts.getRiskContext(PROPERTY))
                .thenReturn(risk(STATUS_NO_COVERAGE, STATUS_AVAILABLE, STATUS_AVAILABLE));

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_PARTIAL);
        assertThat(geography.reasons()).isEmpty();
        assertThat(geography.missingCoverage()).containsExactly(SECTION_FLOOD);
    }

    @Test
    void unreadableSourceNextToEvidenceGivesPartialWithItsOwnStatus() {
        located();
        when(riskContexts.getRiskContext(PROPERTY))
                .thenReturn(risk(STATUS_AVAILABLE, STATUS_AVAILABLE, STATUS_UNAVAILABLE));

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_PARTIAL);
        assertThat(geography.missingCoverage()).containsExactly(SECTION_STORMS);
        assertThat(geography.sources().get(2).status()).isEqualTo(STATUS_UNAVAILABLE);
    }

    @Test
    void sectionLeftOutByTheRiskContextIsUnavailableNotDropped() {
        located();
        when(riskContexts.getRiskContext(PROPERTY)).thenReturn(risk(STATUS_AVAILABLE, null, STATUS_AVAILABLE));

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_PARTIAL);
        assertThat(geography.sources()).hasSize(3);
        assertThat(geography.sources().get(1).source()).isEqualTo(RiskContextDTO.SOURCE_HAZARDS);
        assertThat(geography.sources().get(1).status()).isEqualTo(STATUS_UNAVAILABLE);
        assertThat(geography.missingCoverage()).containsExactly(SECTION_HAZARDS);
    }

    @Test
    void everySourceNotLoadedGivesNoCoverage() {
        located();
        when(riskContexts.getRiskContext(PROPERTY))
                .thenReturn(risk(STATUS_NO_COVERAGE, STATUS_NO_COVERAGE, STATUS_NO_COVERAGE));

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_NO_COVERAGE);
        assertThat(geography.reasons()).isEmpty();
        assertThat(geography.missingCoverage()).containsExactly(SECTION_FLOOD, SECTION_HAZARDS, SECTION_STORMS);
    }

    @Test
    void readErrorWithoutAnyEvidenceIsUnavailableNotNoCoverage() {
        located();
        RiskContextDTO risk = risk(STATUS_NO_COVERAGE, STATUS_UNAVAILABLE, STATUS_NO_COVERAGE);
        when(riskContexts.getRiskContext(PROPERTY)).thenReturn(risk);

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_UNAVAILABLE);
        assertThat(geography.reasons()).containsExactly(RISK_CONTEXT_UNAVAILABLE);
        // what each source said stays visible
        assertThat(geography.sources()).extracting(RiskSource::status)
                .containsExactly(STATUS_NO_COVERAGE, STATUS_UNAVAILABLE, STATUS_NO_COVERAGE);
        assertThat(geography.missingCoverage()).containsExactly(SECTION_FLOOD, SECTION_HAZARDS, SECTION_STORMS);
        assertThat(geography.location()).isNotNull();
        assertThat(geography.riskContext()).isSameAs(risk);
    }

    @Test
    void propertyWithoutParcelPolygonIsNoCoverageForEverySection() {
        located();
        RiskContextDTO risk = new RiskContextDTO();
        risk.setPropertyId(PROPERTY);
        risk.setStatus(STATUS_NO_COVERAGE);
        when(riskContexts.getRiskContext(PROPERTY)).thenReturn(risk);

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_NO_COVERAGE);
        assertThat(geography.reasons()).containsExactly(NO_PARCEL_POLYGON);
        assertThat(geography.sources()).isEmpty();
        assertThat(geography.missingCoverage()).containsExactly(SECTION_FLOOD, SECTION_HAZARDS, SECTION_STORMS);
    }

    @Test
    void riskContextReportedUnavailableKeepsTheLocation() {
        located();
        RiskContextDTO risk = new RiskContextDTO();
        risk.setPropertyId(PROPERTY);
        risk.setStatus(STATUS_UNAVAILABLE);
        when(riskContexts.getRiskContext(PROPERTY)).thenReturn(risk);

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_UNAVAILABLE);
        assertThat(geography.reasons()).containsExactly(RISK_CONTEXT_UNAVAILABLE);
        assertThat(geography.location().county()).isEqualTo("Miami-Dade");
        assertThat(geography.sources()).isEmpty();
        assertThat(geography.missingCoverage()).isEmpty();
    }

    @Test
    void riskContextErrorIsNotThrown() {
        located();
        when(riskContexts.getRiskContext(PROPERTY)).thenThrow(new DataAccessResourceFailureException("down"));

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_UNAVAILABLE);
        assertThat(geography.reasons()).containsExactly(RISK_CONTEXT_UNAVAILABLE);
        assertThat(geography.location()).isNotNull();
        assertThat(geography.riskContext()).isNull();
    }

    @Test
    void propertyRemovedBetweenTheTwoReadsIsNotFound() {
        located();
        when(riskContexts.getRiskContext(PROPERTY)).thenThrow(new PropertyNotFoundException("gone"));

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_UNAVAILABLE);
        assertThat(geography.reasons()).containsExactly(COLLATERAL_PROPERTY_NOT_FOUND);
        assertThat(geography.location()).isNotNull();
    }

    @Test
    void unknownPropertyIsNotFoundWithoutReadingTheRiskContext() {
        when(properties.findCollateralLocation(PROPERTY)).thenReturn(Optional.empty());

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_UNAVAILABLE);
        assertThat(geography.reasons()).containsExactly(COLLATERAL_PROPERTY_NOT_FOUND);
        assertThat(geography.location()).isNull();
        verifyNoInteractions(riskContexts);
    }

    @Test
    void locationReadErrorIsNotThrownSoTheValueAndLtvStillReturn() {
        when(properties.findCollateralLocation(PROPERTY)).thenThrow(new DataAccessResourceFailureException("down"));

        Geography geography = service.describe(PROPERTY);

        assertThat(geography.status()).isEqualTo(GEOGRAPHY_UNAVAILABLE);
        assertThat(geography.reasons()).containsExactly(RISK_CONTEXT_UNAVAILABLE);
        assertThat(geography.location()).isNull();
        assertThat(geography.sources()).isEmpty();
        assertThat(geography.riskContext()).isNull();
        verifyNoInteractions(riskContexts);
    }
}
