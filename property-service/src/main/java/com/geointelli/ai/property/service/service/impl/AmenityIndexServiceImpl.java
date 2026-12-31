package com.geointelli.ai.property.service.service.impl;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.geointelli.ai.property.service.enums.Amenity;
import com.geointelli.ai.property.service.repository.AmenityIndexReader;
import com.geointelli.ai.property.service.repository.AmenityIndexReader.CountyCoverage;
import com.geointelli.ai.property.service.service.AmenityIndexService;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * {@link AmenityIndexService} running {@link AmenityIndexReader#rebuild()} in its own transaction, one at a time on
 * this server; a rebuild asked for by an admin runs on a background thread of its own. The county coverage (about 250
 * rows) is read again at most once a minute, and at once after a rebuild.
 */
@Service
@Slf4j
public class AmenityIndexServiceImpl implements AmenityIndexService {

    /** How long the county coverage read from the database is used before it is read again. */
    static final Duration COVERAGE_MAX_AGE = Duration.ofMinutes(1);
    /** Longest error text kept in the status. */
    private static final int MAX_ERROR_LENGTH = 300;

    private final AmenityIndexReader reader;
    private final TransactionTemplate transactions;
    private final double minCountyShare;
    private final Clock clock;
    private final ExecutorService background;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile Coverage coverage;
    private volatile Status status = new Status(false, null, null, null, Map.of(), null);

    /** The county coverage as read, per amenity, and when it was read. */
    private record Coverage(Map<Amenity, Set<Long>> showing, Map<Amenity, Set<Long>> publishing, Instant readAt) {}

    @Autowired
    public AmenityIndexServiceImpl(AmenityIndexReader reader, PlatformTransactionManager transactionManager,
            @Value("${search.amenities.min-county-share:0.01}") double minCountyShare) {
        this(reader, transactionManager, minCountyShare, Clock.systemUTC(), Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "amenity-index");
            thread.setDaemon(true);
            return thread;
        }));
    }

    AmenityIndexServiceImpl(AmenityIndexReader reader, PlatformTransactionManager transactionManager,
            double minCountyShare, Clock clock, ExecutorService background) {
        this.reader = reader;
        this.transactions = new TransactionTemplate(transactionManager);
        this.transactions.setPropagationBehavior(TransactionTemplate.PROPAGATION_REQUIRES_NEW);
        this.minCountyShare = minCountyShare;
        this.clock = clock;
        this.background = background;
    }

    /** {@inheritDoc} */
    @Override
    public StartResult startRefresh() {
        if (!reader.tablesExist()) return StartResult.TABLES_MISSING;
        if (!running.compareAndSet(false, true)) return StartResult.ALREADY_RUNNING;
        Instant started = markStarted();
        try {
            background.execute(() -> {
                try {
                    rebuildAndRecord(started);
                } catch (RuntimeException failure) {
                    log.warn("Amenity index rebuild asked by an admin failed; the previous rows stay: {}",
                        failure.toString());
                } finally {
                    running.set(false);
                }
            });
        } catch (RejectedExecutionException stopped) {
            running.set(false);
            throw stopped;
        }
        return StartResult.STARTED;
    }

    /** {@inheritDoc} */
    @Override
    public RefreshResult refresh() {
        if (!running.compareAndSet(false, true)) {
            log.info("Amenity index not rebuilt: a rebuild is already running on this server");
            return new RefreshResult(false, Map.of(), 0);
        }
        try {
            return rebuildAndRecord(markStarted());
        } finally {
            running.set(false);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void refreshQuietly(String reason) {
        try {
            if (!reader.tablesExist()) {
                log.debug("Amenity index not rebuilt ({}): migration V78 is not applied", reason);
                return;
            }
            refresh();
        } catch (RuntimeException failure) {
            log.warn("Amenity index rebuild failed ({}); the previous rows stay: {}", reason, failure.toString());
        }
    }

    /** {@inheritDoc} */
    @Override
    public Status status() {
        Status known = status;
        return new Status(running.get(), known.lastStartedAt(), known.lastFinishedAt(), known.lastOutcome(),
            known.properties(), known.lastError());
    }

    /** {@inheritDoc} */
    @Override
    public boolean isBuilt() {
        return current().isPresent();
    }

    /** {@inheritDoc} */
    @Override
    public Set<Long> countiesShowing(Amenity amenity) {
        return current().map(c -> c.showing().get(amenity)).orElse(Set.of());
    }

    /** {@inheritDoc} */
    @Override
    public Set<Long> countiesPublishing(Amenity amenity) {
        return current().map(c -> c.publishing().get(amenity)).orElse(Set.of());
    }

    /** Stops the background thread; a rebuild still running is rolled back. */
    @PreDestroy
    void stop() {
        background.shutdownNow();
    }

    /** Keeps the start of a rebuild in {@link #status}, as soon as it is asked for. */
    private Instant markStarted() {
        Instant started = clock.instant();
        Status last = status;
        status = new Status(true, started, last.lastFinishedAt(), last.lastOutcome(), last.properties(),
            last.lastError());
        return started;
    }

    /** Rebuilds (the caller holds {@link #running}) and keeps the outcome in {@link #status}. */
    private RefreshResult rebuildAndRecord(Instant started) {
        Map<Amenity, Integer> lastWritten = status.properties();
        try {
            RefreshResult result = rebuild();
            status = new Status(false, started, clock.instant(), result.rebuilt() ? Outcome.SUCCESS : Outcome.SKIPPED,
                result.rebuilt() ? result.properties() : lastWritten, null);
            return result;
        } catch (RuntimeException failure) {
            status = new Status(false, started, clock.instant(), Outcome.FAILED, lastWritten, shorten(failure));
            throw failure;
        }
    }

    private RefreshResult rebuild() {
        long started = System.nanoTime();
        if (!reader.tablesExist()) {
            return new RefreshResult(false, Map.of(), 0);
        }
        Optional<Map<Amenity, Integer>> properties = transactions.execute(transaction -> reader.rebuild());
        long millis = (System.nanoTime() - started) / 1_000_000;
        coverage = null;
        if (properties == null || properties.isEmpty()) {
            log.info("Amenity index not rebuilt: another server is rebuilding it");
            return new RefreshResult(false, Map.of(), millis);
        }
        log.info("Amenity index rebuilt in {} ms: {}", millis, properties.get());
        return new RefreshResult(true, properties.get(), millis);
    }

    private static String shorten(RuntimeException failure) {
        String text = failure.getClass().getSimpleName()
            + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH) + "...";
    }

    /** The county coverage, read again when older than {@link #COVERAGE_MAX_AGE}; empty when not built. */
    private Optional<Coverage> current() {
        Coverage known = coverage;
        Instant now = clock.instant();
        if (known == null || Duration.between(known.readAt(), now).compareTo(COVERAGE_MAX_AGE) > 0) {
            known = read(now);
            coverage = known;
        }
        return known.showing().isEmpty() ? Optional.empty() : Optional.of(known);
    }

    /** The coverage table, or nothing when it does not exist (V78 not applied) or is empty (never rebuilt). */
    private Coverage read(Instant now) {
        List<CountyCoverage> rows = reader.tablesExist() ? reader.coverage() : List.of();
        Map<Amenity, Set<Long>> showing = new EnumMap<>(Amenity.class);
        Map<Amenity, Set<Long>> publishing = new EnumMap<>(Amenity.class);
        if (!rows.isEmpty()) {
            for (Amenity amenity : Amenity.values()) {
                showing.put(amenity, new HashSet<>());
                publishing.put(amenity, new HashSet<>());
            }
            for (CountyCoverage row : rows) {
                showing.get(row.amenity()).add(row.countyId());
                if (row.propertiesShowing() >= minCountyShare * row.propertiesWithFeatures()) {
                    publishing.get(row.amenity()).add(row.countyId());
                }
            }
            showing.replaceAll((amenity, ids) -> Set.copyOf(ids));
            publishing.replaceAll((amenity, ids) -> Set.copyOf(ids));
        }
        return new Coverage(showing, publishing, now);
    }
}
