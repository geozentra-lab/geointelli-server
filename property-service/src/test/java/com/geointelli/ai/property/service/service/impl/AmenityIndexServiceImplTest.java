package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import com.geointelli.ai.property.service.enums.Amenity;
import com.geointelli.ai.property.service.repository.AmenityIndexReader;
import com.geointelli.ai.property.service.service.AmenityIndexService.Outcome;
import com.geointelli.ai.property.service.service.AmenityIndexService.RefreshResult;
import com.geointelli.ai.property.service.service.AmenityIndexService.StartResult;
import com.geointelli.ai.property.service.service.AmenityIndexService.Status;

/**
 * {@link AmenityIndexServiceImpl} with a fake reader: the share a county needs to publish an amenity, the coverage
 * read again after a minute or a rebuild, a rebuild started by an admin, and a failed or concurrent one. The SQL is tested by
 * {@code JdbcAmenityIndexReaderTest}.
 */
class AmenityIndexServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");

    private final FakeReader reader = new FakeReader();
    private final MutableClock clock = new MutableClock(NOW);
    private final QueuedExecutor background = new QueuedExecutor();
    private final AmenityIndexServiceImpl index =
        new AmenityIndexServiceImpl(reader, new NoTransactions(), 0.01, clock, background);

    @Test
    @DisplayName("A county publishes an amenity only when at least 1 % of its properties with features show it")
    void shareDecidesWhichCountiesPublish() {
        reader.coverage = List.of(
            new AmenityIndexReader.CountyCoverage(31, Amenity.GARAGE, 1, 582_589),    // one garage: not published
            new AmenityIndexReader.CountyCoverage(31, Amenity.POOL, 111_525, 582_589),
            new AmenityIndexReader.CountyCoverage(42, Amenity.GARAGE, 100, 10_000));  // exactly 1 %: published

        assertThat(index.isBuilt()).isTrue();
        assertThat(index.countiesShowing(Amenity.GARAGE)).containsExactlyInAnyOrder(31L, 42L);
        assertThat(index.countiesPublishing(Amenity.GARAGE)).containsExactly(42L);
        assertThat(index.countiesPublishing(Amenity.POOL)).containsExactly(31L);
        assertThat(index.countiesShowing(Amenity.DOCK)).isEmpty();
    }

    @Test
    @DisplayName("Without the tables or before the first rebuild, the index is not built")
    void notBuilt() {
        reader.tables = false;
        assertThat(index.isBuilt()).isFalse();
        assertThat(index.countiesPublishing(Amenity.POOL)).isEmpty();
        assertThat(index.refresh().rebuilt()).isFalse();
        assertThat(reader.rebuilds).isZero();

        reader.tables = true;
        reader.coverage = List.of();
        clock.now = NOW.plusSeconds(61);
        assertThat(index.isBuilt()).as("tables, no rows yet").isFalse();
    }

    @Test
    @DisplayName("The coverage is read again after a minute, and at once after a rebuild")
    void coverageIsReadAgain() {
        reader.coverage = List.of(new AmenityIndexReader.CountyCoverage(31, Amenity.POOL, 10, 100));
        assertThat(index.countiesShowing(Amenity.POOL)).containsExactly(31L);
        reader.coverage = List.of(new AmenityIndexReader.CountyCoverage(32, Amenity.POOL, 10, 100));

        clock.now = NOW.plusSeconds(59);
        assertThat(index.countiesShowing(Amenity.POOL)).as("still the coverage read a minute ago").containsExactly(31L);
        clock.now = NOW.plusSeconds(61);
        assertThat(index.countiesShowing(Amenity.POOL)).containsExactly(32L);

        reader.coverage = List.of(new AmenityIndexReader.CountyCoverage(33, Amenity.POOL, 10, 100));
        RefreshResult result = index.refresh();
        assertThat(result.rebuilt()).isTrue();
        assertThat(result.properties()).containsEntry(Amenity.POOL, 7);
        assertThat(index.countiesShowing(Amenity.POOL)).containsExactly(33L);
    }

    @Test
    @DisplayName("A rebuild left to another server is reported as not rebuilt, and SKIPPED in the status")
    void concurrentRebuild() {
        reader.busy = true;
        assertThat(index.refresh().rebuilt()).isFalse();
        assertThat(reader.rebuilds).isEqualTo(1);
        assertThat(index.status().lastOutcome()).isEqualTo(Outcome.SKIPPED);
    }

    @Test
    @DisplayName("An admin's rebuild runs in the background, one at a time, and its outcome shows in the status")
    void startRefreshRunsInTheBackground() {
        assertThat(index.status().running()).isFalse();
        assertThat(index.status().lastOutcome()).isNull();

        assertThat(index.startRefresh()).isEqualTo(StartResult.STARTED);
        assertThat(reader.rebuilds).as("not in the caller's thread").isZero();
        assertThat(index.status().running()).isTrue();
        assertThat(index.startRefresh()).isEqualTo(StartResult.ALREADY_RUNNING);
        assertThat(index.refresh().rebuilt()).as("nor in another thread meanwhile").isFalse();
        assertThat(background.queued).hasSize(1);

        clock.now = NOW.plusSeconds(300);
        background.runQueued();
        Status done = index.status();
        assertThat(reader.rebuilds).isEqualTo(1);
        assertThat(done.running()).isFalse();
        assertThat(done.lastOutcome()).isEqualTo(Outcome.SUCCESS);
        assertThat(done.lastStartedAt()).isEqualTo(NOW);
        assertThat(done.lastFinishedAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(done.properties()).containsEntry(Amenity.POOL, 7);
        assertThat(done.lastError()).isNull();
        assertThat(index.startRefresh()).as("free again").isEqualTo(StartResult.STARTED);
    }

    @Test
    @DisplayName("Without the tables of V78, an admin's rebuild is refused")
    void startRefreshWithoutTables() {
        reader.tables = false;
        assertThat(index.startRefresh()).isEqualTo(StartResult.TABLES_MISSING);
        assertThat(background.queued).isEmpty();
    }

    @Test
    @DisplayName("A failed rebuild in the background shows FAILED with its error, and keeps the last counts")
    void failedBackgroundRebuild() {
        index.refresh();
        reader.failure = new IllegalStateException("canceling statement due to statement timeout");
        index.startRefresh();
        background.runQueued();

        Status failed = index.status();
        assertThat(failed.running()).isFalse();
        assertThat(failed.lastOutcome()).isEqualTo(Outcome.FAILED);
        assertThat(failed.lastError())
            .isEqualTo("IllegalStateException: canceling statement due to statement timeout");
        assertThat(failed.properties()).as("those of the last success").containsEntry(Amenity.POOL, 7);
        assertThat(index.startRefresh()).isEqualTo(StartResult.STARTED);
    }

    @Test
    @DisplayName("A failed rebuild is logged, not thrown, and reading the index never starts another")
    void failedRebuildIsNotRetriedBySearches() {
        reader.failure = new IllegalStateException("canceling statement due to statement timeout");
        assertThatCode(() -> index.refreshQuietly("nightly")).doesNotThrowAnyException();
        assertThat(reader.rebuilds).isEqualTo(1);

        index.isBuilt();
        index.countiesPublishing(Amenity.POOL);
        assertThat(reader.rebuilds).as("reading the index never starts a rebuild").isEqualTo(1);
    }

    /** Answers {@link #coverage}; a rebuild throws {@link #failure} or, when {@link #busy}, writes nothing. */
    private static final class FakeReader implements AmenityIndexReader {
        boolean tables = true;
        boolean busy;
        RuntimeException failure;
        List<CountyCoverage> coverage = List.of();
        int rebuilds;

        @Override public boolean tablesExist() { return tables; }

        @Override
        public Optional<Map<Amenity, Integer>> rebuild() {
            rebuilds++;
            if (failure != null) throw failure;
            return busy ? Optional.empty() : Optional.of(Map.of(Amenity.POOL, 7));
        }

        @Override public List<CountyCoverage> coverage() { return new ArrayList<>(coverage); }
    }

    /** Holds the tasks until {@link #runQueued}, as the background thread would. */
    private static final class QueuedExecutor extends AbstractExecutorService {
        final List<Runnable> queued = new ArrayList<>();

        void runQueued() {
            List<Runnable> tasks = List.copyOf(queued);
            queued.clear();
            tasks.forEach(Runnable::run);
        }

        @Override public void execute(Runnable task) { queued.add(task); }

        @Override public void shutdown() {}

        @Override public List<Runnable> shutdownNow() { return List.of(); }

        @Override public boolean isShutdown() { return false; }

        @Override public boolean isTerminated() { return false; }

        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return true; }
    }

    /** Runs the rebuild without a database transaction. */
    private static final class NoTransactions extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }

        @Override protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition d) {}

        @Override protected void doCommit(DefaultTransactionStatus status) {}

        @Override protected void doRollback(DefaultTransactionStatus status) {}
    }

    /** A clock the test moves. */
    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) { this.now = now; }

        @Override public Instant instant() { return now; }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }

        @Override public Clock withZone(ZoneId zone) { return this; }
    }
}
