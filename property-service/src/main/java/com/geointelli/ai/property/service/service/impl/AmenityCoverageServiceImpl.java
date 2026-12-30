package com.geointelli.ai.property.service.service.impl;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.geointelli.ai.property.service.enums.Amenity;
import com.geointelli.ai.property.service.repository.AmenityCoverageReader;
import com.geointelli.ai.property.service.service.AmenityCoverageService;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * {@link AmenityCoverageService} that keeps the answer of {@link AmenityCoverageReader} in memory for
 * {@link #MAX_AGE}. The reader takes minutes, so it runs on its own thread and a search never waits for it; while no
 * answer exists yet, a search that needs one is refused (503) rather than answered as if no county published the
 * amenity.
 */
@Slf4j
@Service
public class AmenityCoverageServiceImpl implements AmenityCoverageService {

    /** How long an answer is used before a new pass is started. Counties are imported far less often. */
    static final Duration MAX_AGE = Duration.ofHours(24);

    private final AmenityCoverageReader reader;
    private final Executor executor;
    private final Clock clock;
    private final AtomicBoolean computing = new AtomicBoolean();
    private volatile Coverage coverage;

    /**
     * The service used by the application: passes run on a single background thread.
     *
     * @param reader reads the publishing counties from the database
     */
    @Autowired
    public AmenityCoverageServiceImpl(AmenityCoverageReader reader) {
        this(reader, Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "amenity-coverage");
            thread.setDaemon(true);
            return thread;
        }), Clock.systemUTC());
    }

    /** For tests: passes run on the given executor (a direct one makes them synchronous) at the given clock. */
    AmenityCoverageServiceImpl(AmenityCoverageReader reader, Executor executor, Clock clock) {
        this.reader = reader;
        this.executor = executor;
        this.clock = clock;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Set<Long>> countiesPublishing(Amenity amenity) {
        Coverage current = coverage;
        if (current == null || current.computedAt().plus(MAX_AGE).isBefore(clock.instant())) {
            startPass();
            current = coverage; // set already when the pass ran on the calling thread
        }
        return current == null ? Optional.empty() : Optional.of(current.counties().get(amenity));
    }

    /** Starts a pass unless one is running. */
    private void startPass() {
        if (!computing.compareAndSet(false, true)) return;
        try {
            executor.execute(this::pass);
        } catch (RejectedExecutionException stopping) {
            computing.set(false);
            log.warn("Amenity coverage pass not started: the executor is shut down");
        }
    }

    /** One pass: every county and amenity. A failure keeps the previous answer; the next call starts a new pass. */
    void pass() {
        try {
            long started = System.nanoTime();
            Map<Amenity, Set<Long>> counties = reader.countiesPublishingEachAmenity();
            coverage = new Coverage(counties, clock.instant());
            log.info("Amenity coverage computed in {} s: {}", (System.nanoTime() - started) / 1_000_000_000,
                counties.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue().size() + " counties")
                    .collect(Collectors.joining(", ")));
        } catch (RuntimeException failure) {
            log.warn("Amenity coverage could not be computed; the next search that needs it retries", failure);
        } finally {
            computing.set(false);
        }
    }

    @PreDestroy
    void stop() {
        if (executor instanceof ExecutorService service) service.shutdownNow();
    }

    /** The last answer: the publishing counties of every amenity, and when they were computed. */
    private record Coverage(Map<Amenity, Set<Long>> counties, Instant computedAt) {
    }
}
