package com.geointelli.ai.property.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.geointelli.ai.property.service.entity.CrmTransactionStage;
import com.geointelli.ai.property.service.entity.LeadStage;

/**
 * SCRUM-111: the open stages that {@link CrmTransactionRepository#findActiveProperties(Long)} gives its query come from
 * the stage enums, so a stage added to them is not left out of the SQL. The query itself is checked on PostgreSQL by
 * RealtorMarketContextDatabaseTest.
 */
class CrmTransactionRepositoryTest {

    @Test
    @DisplayName("Open stages are those a record can still leave: closed, cancelled, converted and lost are not open")
    void openStages() {
        assertThat(Arrays.stream(CrmTransactionStage.values()).filter(CrmTransactionStage::isOpen)).containsExactly(
            CrmTransactionStage.PROSPECT, CrmTransactionStage.VIEWING, CrmTransactionStage.OFFER,
            CrmTransactionStage.UNDER_CONTRACT);
        assertThat(Arrays.stream(LeadStage.values()).filter(LeadStage::isOpen))
            .containsExactly(LeadStage.NEW, LeadStage.CONTACTED, LeadStage.QUALIFIED);
    }

    @Test
    @DisplayName("findActiveProperties(owner) gives the query exactly those stages")
    void stagesGivenToTheQuery() {
        CrmTransactionRepository repository = mock(CrmTransactionRepository.class, CALLS_REAL_METHODS);

        repository.findActiveProperties(7L);

        verify(repository).findActiveProperties(7L, List.of("PROSPECT", "VIEWING", "OFFER", "UNDER_CONTRACT"),
            List.of("NEW", "CONTACTED", "QUALIFIED"));
    }
}
