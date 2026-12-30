package com.geointelli.ai.property.service.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.geointelli.ai.property.service.enums.Amenity;
import com.geointelli.ai.property.service.repository.AmenityCoverageReader;

/**
 * The in-memory answer of {@link AmenityCoverageServiceImpl} (SCRUM-124), with a fake reader: the pass in the
 * background, one pass at a time, its renewal after a day, and a failed pass. The SQL itself is tested by
 * {@code JdbcAmenityCoverageReaderTest}.
 */
class AmenityCoverageServiceImplTest {

    private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");

    private final FakeReader reader = new FakeReader();
    private final List<Runnable> queued = new ArrayList<>();
    /** Holds the passes until {@link #runQueued}, as the background thread would. */
    private final Executor background = queued::add;

    private void runQueued() {
        List<Runnable> tasks = List.copyOf(queued);
        queued.clear();
        tasks.forEach(Runnable::run);
    }

    @Test
    @DisplayName("The answer is the reader's, per amenity")
    void answersWithTheReadersCounties() {
        reader.next = counties(Set.of(31L, 32L), Set.of(31L));
        AmenityCoverageServiceImpl coverage =
            new AmenityCoverageServiceImpl(reader, Runnable::run, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(coverage.countiesPublishing(Amenity.POOL)).contains(Set.of(31L, 32L));
        assertThat(coverage.countiesPublishing(Amenity.GARAGE)).contains(Set.of(31L));
        assertThat(coverage.countiesPublishing(Amenity.DOCK)).contains(Set.of());
        assertThat(reader.calls).as("one pass answers every amenity").isEqualTo(1);
    }

    @Test
    @DisplayName("The first call starts the pass in the background and answers empty until it ends")
    void firstCallStartsThePassInTheBackground() {
        reader.next = counties(Set.of(31L), Set.of());
        AmenityCoverageServiceImpl coverage =
            new AmenityCoverageServiceImpl(reader, background, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(coverage.countiesPublishing(Amenity.POOL)).isEmpty();
        assertThat(coverage.countiesPublishing(Amenity.GARAGE)).isEmpty();
        assertThat(queued).as("one pass, however many calls wait for it").hasSize(1);

        runQueued();
        assertThat(coverage.countiesPublishing(Amenity.POOL)).contains(Set.of(31L));
        assertThat(queued).as("a fresh answer starts no pass").isEmpty();
    }

    @Test
    @DisplayName("After a day the last answer is still used while a new pass computes the next one")
    void anAnswerOlderThanADayIsRenewed() {
        MutableClock clock = new MutableClock(NOW);
        AmenityCoverageServiceImpl coverage = new AmenityCoverageServiceImpl(reader, background, clock);
        reader.next = counties(Set.of(), Set.of());
        coverage.countiesPublishing(Amenity.POOL);
        runQueued();

        reader.next = counties(Set.of(35L), Set.of());
        clock.now = NOW.plus(AmenityCoverageServiceImpl.MAX_AGE).minusSeconds(1);
        assertThat(coverage.countiesPublishing(Amenity.POOL)).contains(Set.of());
        assertThat(queued).isEmpty();

        clock.now = NOW.plus(AmenityCoverageServiceImpl.MAX_AGE).plus(Duration.ofSeconds(1));
        assertThat(coverage.countiesPublishing(Amenity.POOL)).as("the old answer, while the pass runs")
            .contains(Set.of());
        assertThat(queued).hasSize(1);
        runQueued();
        assertThat(coverage.countiesPublishing(Amenity.POOL)).contains(Set.of(35L));
    }

    @Test
    @DisplayName("A failed pass leaves no answer, and the next call starts a new pass")
    void aFailedPassIsRetried() {
        AmenityCoverageServiceImpl coverage =
            new AmenityCoverageServiceImpl(reader, background, Clock.fixed(NOW, ZoneOffset.UTC));
        reader.failure = new IllegalStateException("database unavailable");
        coverage.countiesPublishing(Amenity.POOL);
        runQueued();
        assertThat(coverage.countiesPublishing(Amenity.POOL)).isEqualTo(Optional.empty());
        assertThat(queued).as("the failed pass is started again").hasSize(1);

        reader.failure = null;
        reader.next = counties(Set.of(31L), Set.of());
        runQueued();
        assertThat(coverage.countiesPublishing(Amenity.POOL)).contains(Set.of(31L));
    }

    /** Every amenity without a county, except pools and garages. */
    private static Map<Amenity, Set<Long>> counties(Set<Long> pool, Set<Long> garage) {
        Map<Amenity, Set<Long>> counties = new EnumMap<>(Amenity.class);
        for (Amenity amenity : Amenity.values()) counties.put(amenity, Set.of());
        counties.put(Amenity.POOL, pool);
        counties.put(Amenity.GARAGE, garage);
        return counties;
    }

    /** Answers {@link #next}, or throws {@link #failure}, and counts its calls. */
    private static final class FakeReader implements AmenityCoverageReader {
        Map<Amenity, Set<Long>> next = counties(Set.of(), Set.of());
        RuntimeException failure;
        int calls;

        @Override
        public Map<Amenity, Set<Long>> countiesPublishingEachAmenity() {
            calls++;
            if (failure != null) throw failure;
            return next;
        }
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
