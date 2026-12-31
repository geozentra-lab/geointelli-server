package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.web.server.ResponseStatusException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.geointelli.ai.property.service.config.OnboardingProperties;
import com.geointelli.ai.property.service.dto.AlertRuleRequest;
import com.geointelli.ai.property.service.dto.FinancialRecordQuery;
import com.geointelli.ai.property.service.entity.AlertEventType;
import com.geointelli.ai.property.service.entity.Portfolio;
import com.geointelli.ai.property.service.entity.PropertyContact;
import com.geointelli.ai.property.service.entity.RoleRequest;
import com.geointelli.ai.property.service.entity.RoleRequestStatus;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.mapper.AlertRuleMapper;
import com.geointelli.ai.property.service.mapper.FinancialRecordMapper;
import com.geointelli.ai.property.service.mapper.PortfolioMapper;
import com.geointelli.ai.property.service.mapper.ScenarioMapper;
import com.geointelli.ai.property.service.repository.RealtorLicenseVerificationRepository;
import com.geointelli.ai.property.service.repository.AlertRuleRepository;
import com.geointelli.ai.property.service.repository.ContactRequestOutboxRepository;
import com.geointelli.ai.property.service.repository.HoldingFinancialRecordRepository;
import com.geointelli.ai.property.service.repository.JdbcProfessionalRankingRepository;
import com.geointelli.ai.property.service.repository.PortfolioHoldingRepository;
import com.geointelli.ai.property.service.repository.PortfolioRepository;
import com.geointelli.ai.property.service.repository.PropertyContactRepository;
import com.geointelli.ai.property.service.repository.PropertyRepository;
import com.geointelli.ai.property.service.repository.RoleRequestRepository;
import com.geointelli.ai.property.service.repository.SavedSearchRepository;
import com.geointelli.ai.property.service.repository.ScenarioRepository;
import com.geointelli.ai.property.service.repository.UserRepository;
import com.geointelli.ai.property.service.service.AlertEvaluationScheduleService;
import com.geointelli.ai.property.service.service.CrmInboundContactService;
import com.geointelli.ai.property.service.service.CrmValidationService;
import com.geointelli.ai.property.service.service.CurrentUserService;
import com.geointelli.ai.property.service.service.LenderOrganizationService;
import com.geointelli.ai.property.service.service.OnboardingService;
import com.geointelli.ai.property.service.service.PropertySearchService;
import com.geointelli.ai.property.service.service.PropertySearchValidationService;
import com.geointelli.ai.property.service.service.RoleGrantService;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

/**
 * SCRUM-196: the real services answer 404 when user 7 names a record of another user, exactly as for a missing one,
 * before anything is read further or changed, and their lists only ask for user 7's rows. The user always comes from
 * the token ({@link CurrentUserService}); no method takes an owner from the client.
 */
class UserOwnershipBoundaryTest {
    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private final CurrentUserService current = mock(CurrentUserService.class);
    private final SavedSearchRepository searches = mock(SavedSearchRepository.class);
    private final AlertRuleRepository rules = mock(AlertRuleRepository.class);
    private final PropertyRepository properties = mock(PropertyRepository.class);
    private final PortfolioRepository portfolios = mock(PortfolioRepository.class);
    private final PortfolioHoldingRepository holdings = mock(PortfolioHoldingRepository.class);
    private final HoldingFinancialRecordRepository records = mock(HoldingFinancialRecordRepository.class);
    private final ScenarioRepository scenarios = mock(ScenarioRepository.class);
    private final PropertyContactRepository contacts = mock(PropertyContactRepository.class);
    private final RoleRequestRepository roleRequests = mock(RoleRequestRepository.class);

    private final SavedSearchServiceImpl searchService = new SavedSearchServiceImpl(searches, current,
            mock(PropertySearchService.class), mock(PropertySearchValidationService.class), new ObjectMapper(),
            VALIDATOR, mock(AlertEvaluationScheduleService.class));
    private final AlertRuleServiceImpl ruleService = new AlertRuleServiceImpl(rules, searches, properties, current,
            new AlertRuleMapper(), VALIDATOR, mock(AlertEvaluationScheduleService.class),
            mock(com.geointelli.ai.property.service.service.AlertSearchDefinitionService.class),
            mock(PropertySearchService.class), new com.geointelli.ai.property.service.config.AlertMonitoringProperties());
    private final PortfolioServiceImpl portfolioService = new PortfolioServiceImpl(portfolios, holdings, current,
            mock(PortfolioMapper.class), VALIDATOR);
    private final PortfolioHoldingServiceImpl holdingService = new PortfolioHoldingServiceImpl(portfolios, holdings,
            properties, current, mock(PortfolioMapper.class), VALIDATOR);
    private final HoldingFinancialRecordServiceImpl recordService = new HoldingFinancialRecordServiceImpl(records,
            portfolios, holdings, current, mock(FinancialRecordMapper.class), VALIDATOR);
    private final ScenarioServiceImpl scenarioService = new ScenarioServiceImpl(scenarios, properties, current,
            mock(ScenarioMapper.class));
    private final ContactRequestServiceImpl contactService = new ContactRequestServiceImpl(contacts,
            mock(ContactRequestOutboxRepository.class), mock(UserRepository.class), properties,
            mock(JdbcProfessionalRankingRepository.class),
            mock(CrmValidationService.class), mock(CrmInboundContactService.class), new ObjectMapper(),
            mock(RealtorLicenseVerificationRepository.class));
    private final RoleRequestServiceImpl roleRequestService = new RoleRequestServiceImpl(roleRequests,
            mock(UserRepository.class), current, mock(RoleGrantService.class), mock(OnboardingProperties.class),
            mock(OnboardingService.class), mock(LenderOrganizationService.class));

    @BeforeEach
    void signedInAsUser7() {
        User user = new User();
        user.setId(7L);
        when(current.getCurrentUserEntity()).thenReturn(user);
    }

    private static void notFound(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
    }

    @Test
    void savedSearchesAndAlertRulesOfAnotherUserAre404BeforeAnyChange() {
        notFound(() -> searchService.get(99L));
        notFound(() -> searchService.results(99L, 0, 20));
        notFound(() -> searchService.update(99L, null));
        notFound(() -> searchService.delete(99L));
        verify(searches, times(2)).findByIdAndUser_Id(99L, 7L);
        verify(searches, times(2)).findOwnedForUpdate(99L, 7L);

        notFound(() -> ruleService.get(99L));
        notFound(() -> ruleService.update(99L, null));
        notFound(() -> ruleService.delete(99L));
        verify(rules).findByIdAndUser_Id(99L, 7L);
        verify(rules, times(2)).findOwnedForUpdate(99L, 7L);

        // An alert cannot watch another user's saved search either
        AlertRuleRequest request = new AlertRuleRequest();
        request.setName("Their search");
        request.setEventType(AlertEventType.NEW_MATCH);
        request.setSavedSearchId(10L);
        notFound(() -> ruleService.create(request));
        verify(searches).findOwnedForUpdate(10L, 7L);

        verifyNoMoreInteractions(searches, rules);
    }

    @Test
    void portfolioHoldingAndRecordChainIsCheckedAtEveryLevel() {
        notFound(() -> portfolioService.get(99L));
        notFound(() -> portfolioService.update(99L, null));
        notFound(() -> portfolioService.delete(99L));
        notFound(() -> holdingService.list(99L, 0, 20));
        notFound(() -> holdingService.create(99L, null));
        notFound(() -> holdingService.get(99L, 55L));
        notFound(() -> recordService.list(99L, 55L, new FinancialRecordQuery()));
        notFound(() -> recordService.get(99L, 55L, 1L));
        verifyNoInteractions(holdings, records);

        // User 7's own portfolio 5, but holding 55 belongs to another portfolio: same 404
        when(portfolios.findByIdAndUser_Id(5L, 7L)).thenReturn(Optional.of(new Portfolio()));
        when(portfolios.findOwnedForUpdate(5L, 7L)).thenReturn(Optional.of(new Portfolio()));
        notFound(() -> holdingService.get(5L, 55L));
        notFound(() -> holdingService.delete(5L, 55L));
        notFound(() -> recordService.get(5L, 55L, 1L));
        notFound(() -> recordService.delete(5L, 55L, 1L));
        verify(holdings, times(4)).findByIdAndPortfolio_Id(55L, 5L);
        verify(holdings, never()).delete(any());
        verifyNoInteractions(records);
    }

    @Test
    void scenariosOfAnotherUserAre404() {
        notFound(() -> scenarioService.get(99L));
        notFound(() -> scenarioService.update(99L, null));
        notFound(() -> scenarioService.delete(99L));
        verify(scenarios, times(3)).findByIdAndUser_Id(99L, 7L);
        verifyNoMoreInteractions(scenarios);
    }

    @Test
    void listsOnlyAskForTheSignedInUsersRows() {
        when(searches.findByUser_Id(eq(7L), any())).thenReturn(Page.empty());
        when(rules.findByUser_Id(eq(7L), any())).thenReturn(Page.empty());
        when(portfolios.findByUser_Id(eq(7L), any())).thenReturn(Page.empty());
        when(scenarios.findByUser_Id(eq(7L), any())).thenReturn(Page.empty());

        assertThat(searchService.list(0, 20).content()).isEmpty();
        assertThat(ruleService.list(0, 20).content()).isEmpty();
        assertThat(portfolioService.list(0, 20).content()).isEmpty();
        assertThat(scenarioService.list(0, 20).content()).isEmpty();

        verify(searches).findByUser_Id(eq(7L), any());
        verify(rules).findByUser_Id(eq(7L), any());
        verify(portfolios).findByUser_Id(eq(7L), any());
        verify(scenarios).findByUser_Id(eq(7L), any());
        verifyNoMoreInteractions(searches, rules, portfolios, scenarios);
    }

    @Test
    void contactRequestIsVisibleOnlyToItsTwoParties() {
        PropertyContact contact = new PropertyContact();
        contact.setId(40L);
        contact.setRequesterUserId(7L);
        contact.setProfessionalUserId(8L);
        when(contacts.findById(40L)).thenReturn(Optional.of(contact));

        notFound(() -> contactService.get(9L, 40L));
        notFound(() -> contactService.get(7L, 41L));
    }

    @Test
    void roleRequestOfAnotherUserIs404AndIsNotCancelled() {
        RoleRequest theirs = new RoleRequest();
        theirs.setId(50L);
        theirs.setUserId(8L);
        theirs.setStatus(RoleRequestStatus.PENDING);
        when(roleRequests.findByIdForUpdate(50L)).thenReturn(Optional.of(theirs));

        notFound(() -> roleRequestService.getMine(50L));
        notFound(() -> roleRequestService.cancelMine(50L));
        verify(roleRequests).findByIdAndUserId(50L, 7L);
        verify(roleRequests, never()).saveAndFlush(any());
        assertThat(theirs.getStatus()).isEqualTo(RoleRequestStatus.PENDING);
    }
}
