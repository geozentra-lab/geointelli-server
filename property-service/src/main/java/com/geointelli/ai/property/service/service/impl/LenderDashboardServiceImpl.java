package com.geointelli.ai.property.service.service.impl;

import com.geointelli.ai.property.service.dto.LenderApplicationPipelineCardDTO;
import com.geointelli.ai.property.service.dto.LenderApprovedFundedCardDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralAnalysisDTO;
import com.geointelli.ai.property.service.dto.LenderCollateralExposureCardDTO;
import com.geointelli.ai.property.service.dto.LenderDashboardDTO;
import com.geointelli.ai.property.service.dto.MortgageCalculationRequest;
import com.geointelli.ai.property.service.dto.MortgageContextCardDTO;
import com.geointelli.ai.property.service.entity.LenderOrganization;
import com.geointelli.ai.property.service.service.LenderApplicationPipelineCardService;
import com.geointelli.ai.property.service.service.LenderApprovedFundedService;
import com.geointelli.ai.property.service.service.LenderCollateralExposureCardService;
import com.geointelli.ai.property.service.service.LenderDashboardMortgageContextService;
import com.geointelli.ai.property.service.service.LenderDashboardService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Checks the input and the membership once, then calls each lender card service for that organization. Each card is
 * loaded on its own: when one throws, it is replaced by an ERROR card with null figures (unknown, never 0) and the
 * others are kept; when none of the three organization cards can be loaded, the request fails with 503. The causes are
 * written to the log, not sent to the client.
 * <p>
 * This class is deliberately not {@code @Transactional}: a card failing inside a shared transaction would mark it
 * rollback-only and make the whole response fail. Each card service opens its own read-only transaction.
 */
@Slf4j
@Service
public class LenderDashboardServiceImpl implements LenderDashboardService {

    static final String CARD_ERROR = "This card could not be loaded; the other cards are not affected.";
    static final String UNAVAILABLE = "The lender dashboard is temporarily unavailable";
    static final String NOTE = "The four lender cards for the same organization, each as returned by its own endpoint. "
            + "Only the approved and funded card uses period; the pipeline and collateral cards show the current "
            + "state, and the mortgage context card uses the mortgage inputs given (UNAVAILABLE without any). A card "
            + "that could not be loaded has status ERROR and null figures, and is listed in failedCards; the other "
            + "cards are kept.";

    private final LenderOrganizationService organizations;
    private final LenderApplicationPipelineCardService applicationPipelineService;
    private final LenderApprovedFundedService approvedFundedService;
    private final LenderCollateralExposureCardService collateralExposureService;
    private final LenderDashboardMortgageContextService mortgageContextService;
    private final Clock clock;

    public LenderDashboardServiceImpl(LenderOrganizationService organizations,
                                      LenderApplicationPipelineCardService applicationPipelineService,
                                      LenderApprovedFundedService approvedFundedService,
                                      LenderCollateralExposureCardService collateralExposureService,
                                      LenderDashboardMortgageContextService mortgageContextService,
                                      @Qualifier("lenderDashboardClock") Clock clock) {
        this.organizations = organizations;
        this.applicationPipelineService = applicationPipelineService;
        this.approvedFundedService = approvedFundedService;
        this.collateralExposureService = collateralExposureService;
        this.mortgageContextService = mortgageContextService;
        this.clock = clock;
    }

    /** {@inheritDoc} */
    @Override
    public LenderDashboardDTO getDashboard(Long actor, Long organizationId, LocalDate fromDate, LocalDate toDate,
                                           MortgageCalculationRequest mortgageInputs) {
        // 1. Invalid input fails the whole request with 400, before any card is loaded
        if (organizationId == null || organizationId <= 0) {
            throw new IllegalArgumentException("organizationId must be positive");
        }
        LenderApprovedFundedCardDTO.Period period = approvedFundedService.resolvePeriod(fromDate, toDate);
        Instant generatedAt = clock.instant();
        List<String> failedCards = new ArrayList<>();
        // The mortgage card reads no record: it only checks and calculates the inputs given. Invalid inputs are a 400
        // like the other input errors; any other failure only fails this card.
        MortgageContextCardDTO mortgageContext;
        try {
            mortgageContext = mortgageContextService.getMortgageContextCard(mortgageInputs);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("Lender dashboard card {} could not be loaded", LenderDashboardDTO.CARD_MORTGAGE_CONTEXT, e);
            failedCards.add(LenderDashboardDTO.CARD_MORTGAGE_CONTEXT);
            mortgageContext = new MortgageContextCardDTO(MortgageContextCardDTO.SCOPE_SUPPLIED_INPUTS,
                    LocalDateTime.ofInstant(generatedAt, ZoneOffset.UTC), MortgageContextCardDTO.STATUS_ERROR,
                    CARD_ERROR, null, null);
        }

        // 2. Organization scope: a foreign organization is the same 404 as a missing one; no card is loaded
        LenderOrganization organization = organizations.requireAccess(actor, organizationId, false);

        LenderDashboardDTO dashboard = new LenderDashboardDTO();
        dashboard.setOrganizationId(organizationId);
        dashboard.setOrganizationName(organization.getName());
        dashboard.setGeneratedAt(generatedAt);
        dashboard.setPeriod(period);
        dashboard.setNote(NOTE);
        dashboard.setMortgageContext(mortgageContext);

        // 3. Each organization card alone, with the same organizationId: a failure becomes an ERROR card
        dashboard.setApplicationPipeline(load(LenderDashboardDTO.CARD_APPLICATION_PIPELINE, failedCards,
                () -> applicationPipelineService.getCard(actor, organizationId),
                () -> new LenderApplicationPipelineCardDTO(organizationId,
                        LenderApplicationPipelineCardDTO.STATUS_ERROR, CARD_ERROR, generatedAt,
                        null, null, null, null)));
        // The resolved dates are passed, so the card covers exactly the dashboard period
        dashboard.setApprovedFunded(load(LenderDashboardDTO.CARD_APPROVED_FUNDED, failedCards,
                () -> approvedFundedService.getCard(actor, organizationId, period.fromDate(), period.toDate()),
                () -> new LenderApprovedFundedCardDTO(organizationId, null,
                        LenderApprovedFundedCardDTO.STATUS_ERROR, CARD_ERROR, generatedAt, period,
                        null, null, null, null)));
        dashboard.setCollateralExposure(load(LenderDashboardDTO.CARD_COLLATERAL_EXPOSURE, failedCards,
                () -> collateralExposureService.getCard(actor, organizationId),
                () -> new LenderCollateralExposureCardDTO(organizationId,
                        LenderCollateralExposureCardDTO.STATUS_ERROR, CARD_ERROR, generatedAt, null,
                        null, null, null, null, null, null, null, null, null,
                        LenderCollateralAnalysisDTO.DISCLAIMER)));
        // The collateral card is also ERROR, with its own counts, when none of the applications could be analysed
        if (LenderCollateralExposureCardDTO.STATUS_ERROR.equals(dashboard.getCollateralExposure().status())
                && !failedCards.contains(LenderDashboardDTO.CARD_COLLATERAL_EXPOSURE)) {
            failedCards.add(LenderDashboardDTO.CARD_COLLATERAL_EXPOSURE);
        }

        // 4. No organization card at all is an outage, not a dashboard: 503, the causes are in the log
        if (failedCards.containsAll(List.of(LenderDashboardDTO.CARD_APPLICATION_PIPELINE,
                LenderDashboardDTO.CARD_APPROVED_FUNDED, LenderDashboardDTO.CARD_COLLATERAL_EXPOSURE))) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, UNAVAILABLE);
        }
        dashboard.setFailedCards(List.copyOf(failedCards));
        dashboard.setStatus(status(dashboard, failedCards));
        return dashboard;
    }

    /** Runs one card; on any exception, logs it, records the card name and returns the ERROR card instead. */
    private static <T> T load(String cardName, List<String> failedCards, Supplier<T> loader, Supplier<T> errorCard) {
        try {
            return loader.get();
        } catch (RuntimeException e) {
            log.warn("Lender dashboard card {} could not be loaded", cardName, e);
            failedCards.add(cardName);
            return errorCard.get();
        }
    }

    /**
     * PARTIAL if some cards failed; EMPTY if the three organization cards are EMPTY and the mortgage card has no
     * input; OK otherwise.
     */
    private static String status(LenderDashboardDTO dashboard, List<String> failedCards) {
        if (!failedCards.isEmpty()) {
            return LenderDashboardDTO.STATUS_PARTIAL;
        }
        boolean empty = LenderApplicationPipelineCardDTO.STATUS_EMPTY
                .equals(dashboard.getApplicationPipeline().status())
                && LenderApprovedFundedCardDTO.STATUS_EMPTY.equals(dashboard.getApprovedFunded().status())
                && LenderCollateralExposureCardDTO.STATUS_EMPTY.equals(dashboard.getCollateralExposure().status())
                && MortgageContextCardDTO.STATUS_UNAVAILABLE.equals(dashboard.getMortgageContext().status());
        return empty ? LenderDashboardDTO.STATUS_EMPTY : LenderDashboardDTO.STATUS_OK;
    }
}
