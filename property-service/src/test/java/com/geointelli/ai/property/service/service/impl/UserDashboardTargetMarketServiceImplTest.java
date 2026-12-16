package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.geointelli.ai.property.service.dto.CountyLocationDTO;
import com.geointelli.ai.property.service.dto.MarketInventoryDemandDTO;
import com.geointelli.ai.property.service.dto.MarketPriceStatisticsDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO;
import com.geointelli.ai.property.service.dto.MarketSummaryDTO.SectionDTO;
import com.geointelli.ai.property.service.dto.TargetMarketCardDTO;
import com.geointelli.ai.property.service.dto.UserPreferencesDTO;
import com.geointelli.ai.property.service.repository.CountyRepository;
import com.geointelli.ai.property.service.service.MarketSummaryService;
import com.geointelli.ai.property.service.service.UserProfileService;

/**
 * SCRUM-100: the card shows the market summary of a county saved in the caller's preferences, unchanged, and is
 * UNAVAILABLE without any figure when there is no target county or no evidence.
 */
class UserDashboardTargetMarketServiceImplTest {
    private static final Long MIAMI_DADE = 3L;
    private static final Long BROWARD = 7L;
    private static final LocalDate FROM = LocalDate.of(2025, 11, 1);
    private static final LocalDate TO = LocalDate.of(2026, 10, 31);

    private final UserProfileService profile = mock(UserProfileService.class);
    private final CountyRepository counties = mock(CountyRepository.class);
    private final MarketSummaryService markets = mock(MarketSummaryService.class);
    private final UserDashboardTargetMarketServiceImpl service =
            new UserDashboardTargetMarketServiceImpl(profile, counties, markets);

    private void givenTargets(Long... ids) {
        UserPreferencesDTO preferences = new UserPreferencesDTO();
        List<CountyLocationDTO> targets = new ArrayList<>();
        for (Long id : ids) {
            CountyLocationDTO county = new CountyLocationDTO();
            county.setCountyId(id);
            targets.add(county);
        }
        preferences.setTargetLocations(targets);
        when(profile.getPreferences()).thenReturn(preferences);
    }

    private static SectionDTO section(LocalDate latestDataDate) {
        SectionDTO section = new SectionDTO();
        section.setLatestDataDate(latestDataDate);
        return section;
    }

    private static MarketSummaryDTO summary(String status) {
        MarketSummaryDTO summary = new MarketSummaryDTO();
        summary.setStatus(status);
        MarketPriceStatisticsDTO prices = new MarketPriceStatisticsDTO();
        prices.setPeriodFrom(FROM);
        prices.setPeriodTo(TO);
        summary.setPrices(prices);
        summary.getSections().add(section(LocalDate.of(2026, 9, 30)));
        summary.getSections().add(section(null));
        summary.getSections().add(section(TO));
        return summary;
    }

    private void givenMarket(Long countyId, String fips, MarketSummaryDTO summary) {
        when(counties.findFipsCodeById(countyId)).thenReturn(Optional.of(fips));
        when(markets.getSummary("COUNTY-" + fips, null, null, null, null)).thenReturn(summary);
    }

    private static void assertUnavailable(TargetMarketCardDTO card, String reason) {
        assertThat(card.getStatus()).isEqualTo(TargetMarketCardDTO.STATUS_UNAVAILABLE);
        assertThat(card.getUnavailableReason()).isEqualTo(reason);
        assertThat(card.getError()).isNotBlank();
        assertThat(card.getSummary()).isNull();
        assertThat(card.getPeriodFrom()).isNull();
        assertThat(card.getPeriodTo()).isNull();
        assertThat(card.getLatestDataDate()).isNull();
    }

    @Test
    @DisplayName("Without countyId: the first saved county, its summary unchanged, the period and the freshness")
    void firstTargetByDefault() {
        givenTargets(MIAMI_DADE, BROWARD);
        MarketSummaryDTO summary = summary(MarketSummaryDTO.STATUS_COMPLETE);
        givenMarket(MIAMI_DADE, "12086", summary);

        TargetMarketCardDTO card = service.getTargetMarketCard(null);

        assertThat(card.getScope()).isEqualTo(TargetMarketCardDTO.SCOPE_CURRENT_USER);
        assertThat(card.getGeneratedAt()).isNotNull();
        assertThat(card.getStatus()).isEqualTo(TargetMarketCardDTO.STATUS_OK);
        assertThat(card.getUnavailableReason()).isNull();
        assertThat(card.getError()).isNull();
        assertThat(card.getTargetMarket().getCountyId()).isEqualTo(MIAMI_DADE);
        assertThat(card.getTargetMarkets()).extracting(CountyLocationDTO::getCountyId)
                .containsExactly(MIAMI_DADE, BROWARD);
        assertThat(card.getSummary()).isSameAs(summary);
        assertThat(card.getPeriodFrom()).isEqualTo(FROM);
        assertThat(card.getPeriodTo()).isEqualTo(TO);
        assertThat(card.getLatestDataDate()).isEqualTo(TO);
    }

    @Test
    @DisplayName("With countyId: that saved county")
    void chosenTarget() {
        givenTargets(MIAMI_DADE, BROWARD);
        givenMarket(BROWARD, "12011", summary(MarketSummaryDTO.STATUS_COMPLETE));

        TargetMarketCardDTO card = service.getTargetMarketCard(BROWARD);

        assertThat(card.getTargetMarket().getCountyId()).isEqualTo(BROWARD);
        verify(markets).getSummary("COUNTY-12011", null, null, null, null);
    }

    @ParameterizedTest
    @ValueSource(strings = { MarketSummaryDTO.STATUS_PARTIAL, MarketSummaryDTO.STATUS_INSUFFICIENT_DATA })
    @DisplayName("Partial or thin evidence is an OK card: the summary says what is missing")
    void partialEvidence(String summaryStatus) {
        givenTargets(MIAMI_DADE);
        givenMarket(MIAMI_DADE, "12086", summary(summaryStatus));

        TargetMarketCardDTO card = service.getTargetMarketCard(null);

        assertThat(card.getStatus()).isEqualTo(TargetMarketCardDTO.STATUS_OK);
        assertThat(card.getSummary().getStatus()).isEqualTo(summaryStatus);
    }

    @Test
    @DisplayName("Without sales or listings the period is the one of the inventory and demand")
    void periodOfTheIndicators() {
        givenTargets(MIAMI_DADE);
        MarketSummaryDTO summary = summary(MarketSummaryDTO.STATUS_PARTIAL);
        summary.setPrices(new MarketPriceStatisticsDTO());
        MarketInventoryDemandDTO indicators = new MarketInventoryDemandDTO();
        indicators.setPeriodFrom(FROM.plusMonths(1));
        indicators.setPeriodTo(TO);
        summary.setInventoryDemand(indicators);
        givenMarket(MIAMI_DADE, "12086", summary);

        TargetMarketCardDTO card = service.getTargetMarketCard(null);

        assertThat(card.getPeriodFrom()).isEqualTo(FROM.plusMonths(1));
        assertThat(card.getPeriodTo()).isEqualTo(TO);
    }

    @Test
    @DisplayName("With rents only, as on production today, the card is OK without a period")
    void rentsOnlyHaveNoPeriod() {
        givenTargets(MIAMI_DADE);
        MarketSummaryDTO summary = summary(MarketSummaryDTO.STATUS_PARTIAL);
        summary.setPrices(new MarketPriceStatisticsDTO());
        summary.setInventoryDemand(new MarketInventoryDemandDTO());
        givenMarket(MIAMI_DADE, "12086", summary);

        TargetMarketCardDTO card = service.getTargetMarketCard(null);

        assertThat(card.getStatus()).isEqualTo(TargetMarketCardDTO.STATUS_OK);
        assertThat(card.getSummary()).isSameAs(summary);
        assertThat(card.getPeriodFrom()).isNull();
        assertThat(card.getPeriodTo()).isNull();
        assertThat(card.getLatestDataDate()).isEqualTo(TO);
    }

    @Test
    @DisplayName("No saved county: UNAVAILABLE, NO_TARGET_MARKET, and no market is guessed")
    void noTarget() {
        givenTargets();

        TargetMarketCardDTO card = service.getTargetMarketCard(null);

        assertUnavailable(card, TargetMarketCardDTO.REASON_NO_TARGET_MARKET);
        assertThat(card.getTargetMarket()).isNull();
        assertThat(card.getTargetMarkets()).isEmpty();
        verifyNoInteractions(counties, markets);
    }

    @Test
    @DisplayName("County without a FIPS code: UNAVAILABLE, MARKET_NOT_SUPPORTED")
    void noFipsCode() {
        givenTargets(MIAMI_DADE);
        when(counties.findFipsCodeById(MIAMI_DADE)).thenReturn(Optional.empty());

        TargetMarketCardDTO card = service.getTargetMarketCard(null);

        assertUnavailable(card, TargetMarketCardDTO.REASON_MARKET_NOT_SUPPORTED);
        assertThat(card.getTargetMarket().getCountyId()).isEqualTo(MIAMI_DADE);
        verifyNoInteractions(markets);
    }

    @Test
    @DisplayName("No evidence for the county: UNAVAILABLE, NO_MARKET_DATA")
    void noEvidence() {
        givenTargets(MIAMI_DADE);
        givenMarket(MIAMI_DADE, "12086", summary(MarketSummaryDTO.STATUS_NO_DATA));

        TargetMarketCardDTO card = service.getTargetMarketCard(null);

        assertUnavailable(card, TargetMarketCardDTO.REASON_NO_MARKET_DATA);
        assertThat(card.getTargetMarket().getCountyId()).isEqualTo(MIAMI_DADE);
    }

    @Test
    @DisplayName("A county that is not in my preferences is a 404 before any county or market is read")
    void countyNotMine() {
        givenTargets(MIAMI_DADE);

        assertThatThrownBy(() -> service.getTargetMarketCard(BROWARD))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        verifyNoInteractions(counties, markets);
    }

    @ParameterizedTest
    @ValueSource(longs = { 0, -1 })
    @DisplayName("A countyId that is not positive is a 400 before the preferences are read")
    void invalidCountyId(long countyId) {
        assertThatThrownBy(() -> service.getTargetMarketCard(countyId))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(profile, counties, markets);
    }

    @Test
    @DisplayName("Without a token the 401 of the preferences is kept")
    void noToken() {
        when(profile.getPreferences()).thenThrow(new ResponseStatusException(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> service.getTargetMarketCard(null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
        verifyNoInteractions(counties, markets);
    }
}
