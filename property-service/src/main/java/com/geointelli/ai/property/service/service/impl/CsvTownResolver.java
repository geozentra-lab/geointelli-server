package com.geointelli.ai.property.service.service.impl;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.apache.commons.csv.CSVRecord;

import com.geointelli.ai.property.service.entity.CountySubdivision;
import com.geointelli.ai.property.service.exception.ImportRowRejectedException;
import com.geointelli.ai.property.service.repository.CountySubdivisionRepository;

/**
 * The town of a {@code properties.csv} row, where the county assesses property by town (Connecticut, SCRUM-226).
 * <p>
 * In a county without towns (Florida, Arizona) the town columns are ignored and every row gets no town, as before.
 * In a county with towns each row names its town, by its 10-digit Census code ({@code town_geoid}) or by its name
 * within the county ({@code town}); with both, they must name the same town. A row with a missing or unknown town is
 * rejected ({@link ImportRowRejectedException}); the rest of the file goes on.
 * <p>
 * One resolver per file: answers are kept, so a county and a town are looked up once each, not once per row. Not
 * thread-safe.
 */
final class CsvTownResolver {

    static final String GEOID_COLUMN = "town_geoid";
    static final String NAME_COLUMN = "town";
    /** The county has towns and the row names none. */
    static final String TOWN_REQUIRED = "TOWN_REQUIRED";
    /** The row names a town the county does not have, or a name shared by two of its towns. */
    static final String UNKNOWN_TOWN = "UNKNOWN_TOWN";

    private record Town(Long id, String name) {
        static Town of(CountySubdivision town) {
            return new Town(town.getId(), town.getName());
        }
    }

    private final CountySubdivisionRepository towns;
    private final Map<Long, Boolean> countiesWithTowns = new HashMap<>();
    private final Map<String, Optional<Town>> byGeoid = new HashMap<>();
    private final Map<String, List<Town>> byName = new HashMap<>();

    CsvTownResolver(CountySubdivisionRepository towns) {
        this.towns = towns;
    }

    /**
     * @return the town ({@code county_subdivisions.id}) of the row; null when the county has no towns
     * @throws ImportRowRejectedException when the county has towns and the row names none, or one it does not have
     */
    Long townId(CSVRecord record, Long countyId) {
        if (!countiesWithTowns.computeIfAbsent(countyId, towns::hasTowns)) {
            return null;
        }
        String geoid = value(record, GEOID_COLUMN);
        String name = value(record, NAME_COLUMN);
        if (geoid == null && name == null) {
            throw new ImportRowRejectedException(TOWN_REQUIRED, "This county assesses property by town: give "
                + GEOID_COLUMN + " (10-digit Census code) or " + NAME_COLUMN);
        }
        if (geoid != null) {
            Town town = byGeoid.computeIfAbsent(countyId + ":" + geoid,
                    key -> towns.findTownByGeoid(countyId, geoid).map(Town::of))
                .orElseThrow(() -> new ImportRowRejectedException(UNKNOWN_TOWN,
                    GEOID_COLUMN + " " + geoid + " is not a town of this county"));
            if (name != null && !name.equalsIgnoreCase(town.name())) {
                throw new ImportRowRejectedException(UNKNOWN_TOWN,
                    GEOID_COLUMN + " " + geoid + " is " + town.name() + ", not " + name);
            }
            return town.id();
        }
        List<Town> named = byName.computeIfAbsent(countyId + ":" + name.toLowerCase(Locale.ROOT),
            key -> towns.findTownsByName(countyId, name).stream().map(Town::of).toList());
        if (named.isEmpty()) {
            throw new ImportRowRejectedException(UNKNOWN_TOWN, NAME_COLUMN + " " + name + " is not a town of this county");
        }
        if (named.size() > 1) {
            throw new ImportRowRejectedException(UNKNOWN_TOWN,
                "Several towns of this county are named " + name + ": give " + GEOID_COLUMN);
        }
        return named.get(0).id();
    }

    /** The trimmed value of the column; null when the file has no such column or the value is blank. */
    private static String value(CSVRecord record, String column) {
        if (!record.isMapped(column)) {
            return null;
        }
        String value = record.get(column);
        return value == null || value.isBlank() ? null : value.trim();
    }
}
