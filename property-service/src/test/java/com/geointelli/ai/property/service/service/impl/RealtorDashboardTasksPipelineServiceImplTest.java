package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.geointelli.ai.property.service.dto.CrmPipelineDTO;
import com.geointelli.ai.property.service.dto.CrmTaskSummaryDTO;
import com.geointelli.ai.property.service.dto.RealtorTasksPipelineCardDTO.PipelineSection;
import com.geointelli.ai.property.service.entity.CrmTransactionStage;
import com.geointelli.ai.property.service.entity.User;
import com.geointelli.ai.property.service.repository.CrmTaskRepository;
import com.geointelli.ai.property.service.service.CrmTaskService;
import com.geointelli.ai.property.service.service.CrmTransactionService;
import com.geointelli.ai.property.service.service.CurrentUserService;

/** The pipeline section of the realtor tasks-and-pipeline card shows what the deal pipeline service returns. */
class RealtorDashboardTasksPipelineServiceImplTest {
    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    private final CrmTaskService tasks = mock(CrmTaskService.class);
    private final CrmTransactionService transactions = mock(CrmTransactionService.class);
    private final CrmTaskRepository taskRepository = mock(CrmTaskRepository.class);
    private final CurrentUserService currentUser = mock(CurrentUserService.class);
    private final RealtorDashboardTasksPipelineServiceImpl service = new RealtorDashboardTasksPipelineServiceImpl(
        tasks, transactions, taskRepository, currentUser, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void setUp() {
        User user = new User();
        user.setId(7L);
        when(currentUser.getCurrentUserEntity()).thenReturn(user);
        when(tasks.summary()).thenReturn(new CrmTaskSummaryDTO(0, 0, 0, 0, 0, 0, NOW));
        when(taskRepository.findByUserIdAndStatusInAndDueAtBeforeOrderByDueAtAsc(anyLong(), any(), any(), any()))
            .thenReturn(List.of());
        when(taskRepository.findByUserIdAndStatusInAndDueAtBetweenOrderByDueAtAsc(anyLong(), any(), any(), any(), any()))
            .thenReturn(List.of());
    }

    private static Map<CrmTransactionStage, Long> stages(long prospect, long viewing, long offer, long underContract,
            long closed, long cancelled) {
        var stages = new EnumMap<CrmTransactionStage, Long>(CrmTransactionStage.class);
        stages.put(CrmTransactionStage.PROSPECT, prospect);
        stages.put(CrmTransactionStage.VIEWING, viewing);
        stages.put(CrmTransactionStage.OFFER, offer);
        stages.put(CrmTransactionStage.UNDER_CONTRACT, underContract);
        stages.put(CrmTransactionStage.CLOSED, closed);
        stages.put(CrmTransactionStage.CANCELLED, cancelled);
        return stages;
    }

    @Test
    void pipelineSectionCarriesTheOpenPipelineValueAndTheOpenDealsWithoutPrice() {
        when(transactions.pipeline()).thenReturn(new CrmPipelineDTO(5, stages(1, 1, 1, 0, 1, 1),
            new BigDecimal("750000.00"), 1, NOW));

        PipelineSection pipeline = service.getTasksPipelineCard(5, 7).getPipeline();

        assertThat(pipeline.total()).isEqualTo(5);
        assertThat(pipeline.open()).isEqualTo(3);
        assertThat(pipeline.byStage()).containsEntry(CrmTransactionStage.CLOSED, 1L);
        assertThat(pipeline.openPipelineValue()).isEqualTo(new BigDecimal("750000.00"));
        assertThat(pipeline.openDealsWithoutPrice()).isEqualTo(1);
    }

    @Test
    void aUserWithoutDealsGetsAZeroValueWithTwoDecimals() {
        when(transactions.pipeline()).thenReturn(new CrmPipelineDTO(0, stages(0, 0, 0, 0, 0, 0),
            BigDecimal.ZERO.setScale(2), 0, NOW));

        PipelineSection pipeline = service.getTasksPipelineCard(5, 7).getPipeline();

        assertThat(pipeline.open()).isZero();
        assertThat(pipeline.openPipelineValue()).isEqualTo(new BigDecimal("0.00"));
        assertThat(pipeline.openDealsWithoutPrice()).isZero();
    }
}
