package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import com.geointelli.ai.property.service.enums.PlaceType;
import com.geointelli.ai.property.service.repository.PlaceSearchReader;
import com.geointelli.ai.property.service.service.PlaceSearchIndexService.RefreshResult;

/**
 * The rebuild of the place-name index (SCRUM-219): skipped while migration V64 is not applied, run in a transaction
 * of its own, and never failing its caller (a reference data import) through refreshQuietly.
 */
class PlaceSearchIndexServiceImplTest {

    private final PlaceSearchReader reader = mock(PlaceSearchReader.class);
    private final RecordingTransactions transactions = new RecordingTransactions();
    private final PlaceSearchIndexServiceImpl service = new PlaceSearchIndexServiceImpl(reader, transactions);

    @Test
    @DisplayName("Without the index table nothing is rebuilt and no transaction is opened")
    void withoutTable() {
        when(reader.hasTable(PlaceSearchReader.INDEX_TABLE)).thenReturn(false);

        RefreshResult result = service.refresh();

        assertThat(result.rebuilt()).isFalse();
        assertThat(result.rows()).isEmpty();
        verify(reader, never()).rebuildIndex();
        assertThat(transactions.begun).isZero();
        assertThatCode(() -> service.refreshQuietly("test")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("With the table: rebuilt in a new transaction, committed, with the rows per type")
    void rebuilt() {
        when(reader.hasTable(PlaceSearchReader.INDEX_TABLE)).thenReturn(true);
        when(reader.rebuildIndex()).thenReturn(Map.of(PlaceType.STATE, 52, PlaceType.COUNTY, 3144));

        RefreshResult result = service.refresh();

        assertThat(result.rebuilt()).isTrue();
        assertThat(result.rows()).containsEntry(PlaceType.COUNTY, 3144).hasSize(2);
        assertThat(result.durationMillis()).isNotNegative();
        assertThat(transactions.propagation).isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(transactions.committed).isEqualTo(1);
    }

    @Test
    @DisplayName("refreshQuietly rolls back and swallows a failed rebuild; refresh lets it through")
    void failure() {
        when(reader.hasTable(PlaceSearchReader.INDEX_TABLE)).thenReturn(true);
        when(reader.rebuildIndex()).thenThrow(new QueryTimeoutException("canceling statement due to timeout"));

        assertThatCode(() -> service.refreshQuietly("after reference data job 7 (ZCTA)")).doesNotThrowAnyException();
        assertThat(transactions.rolledBack).isEqualTo(1);
        assertThat(transactions.committed).isZero();
        assertThatThrownBy(service::refresh)
                .isInstanceOf(QueryTimeoutException.class);
    }

    /** Counts the transactions the service opens; no database. */
    private static final class RecordingTransactions extends AbstractPlatformTransactionManager {
        int begun;
        int committed;
        int rolledBack;
        int propagation = -1;

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            begun++;
            propagation = definition.getPropagationBehavior();
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            committed++;
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            rolledBack++;
        }
    }
}
