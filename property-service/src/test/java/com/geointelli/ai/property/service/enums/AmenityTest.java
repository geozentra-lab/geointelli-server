package com.geointelli.ai.property.service.enums;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * The description rules of each amenity (SCRUM-124), on descriptions found on RDS: what counts, and the look-alikes
 * that must not.
 */
class AmenityTest {

    @ParameterizedTest(name = "{0} shows {1}")
    @CsvSource(delimiter = '|', value = {
        "POOL - RESIDENTIAL|POOL",
        "SWPOOL|POOL",
        "IGPOOL VINYL|POOL",
        "AGPOOL|POOL",
        "POOL 01 SCREENED|POOL",
        "A/C-POOL HEATERS|POOL",
        "WHIRLPOOL - ATTACHED TO POOL (WHIRLPOOL AREA ONLY)|POOL SPA",
        "swimming pool|POOL",
        "SPA|SPA",
        "SPA/JAC/HT|SPA",
        "HOT TUB/SPA|SPA",
        "HOTTUBB|SPA",
        "JACUZZI - TYPE B|SPA",
        "2 SPAS|SPA",
        "SPA/WHIRLPOOL/HOT TUB|SPA",
        "WHIRLPOOL|SPA",
        "POOL WITH SCREEN ENCLOSURE & SPA|POOL SPA",
        "GARAGE 2 VEHICLE|GARAGE",
        "DETACHED GARAGE|GARAGE",
        "GAT - ATTACHED GARAGE|GARAGE",
        "GARAGE APARTMENT (MIX)|GARAGE",
        "FIREPLACE|FIREPLACE",
        "FIREPLACE PREFAB|FIREPLACE",
        "FIREPLCE|FIREPLACE",
        "FIRE PLACE|FIREPLACE",
        "DOCK|DOCK",
        "BOAT DOCK|DOCK",
        "BOAT LIFT|DOCK",
        "BOATLIFT|DOCK",
        "BOAT SLIP|DOCK",
        "BOATHOUSE|DOCK",
        "BOAT HSE|DOCK",
        "DOCKOMINIUM|DOCK"})
    void descriptionShowsExactlyTheseAmenities(String description, String amenities) {
        assertThat(shown(description)).isEqualTo(amenities);
    }

    @ParameterizedTest(name = "{0} shows nothing")
    @CsvSource(delimiter = '|', value = {
        "COVERED PATIO",
        "PARKING SPACE",
        "PARKING SPACES",
        "WHIRLPOOL BATH TUB",
        "WHIRLPOOL TUB",
        "PARKING GARAGE",
        "PARKING GARAGE, LOW - PRECAST FRAME AND FLOORS",
        "FIREPLACE NON-FUNCTIONING",
        "FIREPLACE, NON-FUNCTIONING",
        "LOADING DOCK",
        "DOCK - LOADING",
        "CONC LOADING DOCK",
        "BOAT RAMP",
        "CARPORT 2 VEHICLE",
        "SCREEN ENCLOSURE"})
    void lookAlikesShowNothing(String description) {
        assertThat(shown(description)).isEmpty();
    }

    @org.junit.jupiter.api.Test
    void aMissingDescriptionShowsNothing() {
        assertThat(Arrays.stream(Amenity.values()).noneMatch(amenity -> amenity.shownBy(null))).isTrue();
    }

    /** The amenities the description shows, in declaration order, separated by spaces. */
    private static String shown(String description) {
        return String.join(" ", Arrays.stream(Amenity.values()).filter(amenity -> amenity.shownBy(description))
            .map(Amenity::name).toList());
    }
}
