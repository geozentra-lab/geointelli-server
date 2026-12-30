package com.geointelli.ai.property.service.service.impl;

import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.bool;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.columnList;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.coordinate;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.countyFips;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.integer;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.number;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.oneOf;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.required;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.text;
import static com.geointelli.ai.property.service.service.impl.ReferenceDataRows.values;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.csv.CSVRecord;

import com.geointelli.ai.property.service.service.impl.ReferenceDataRows.Column;
import com.geointelli.ai.property.service.service.impl.ReferenceDataRows.RowMapper;

/**
 * Row checks of the map overlay reference files (migration V76): crime per city, building permit counts,
 * development permits, transit stops and transit routes. Same rules as {@link ReferenceDataRows}: every row must
 * belong to the state of the import, an empty cell is unknown (null), and a malformed value rejects the row with a
 * message naming the column. Lengths are checked here so a too-long value names its column instead of failing the
 * whole COPY.
 */
public final class MapOverlayReferenceRows {

    /** Transit modes of {@code transit_stops} and {@code transit_routes}. */
    public static final Set<String> TRANSIT_MODES = Set.of("BUS", "METRORAIL", "METROMOVER", "COMMUTER_RAIL");
    /** Geography levels of {@code building_permit_counts}. */
    public static final Set<String> PERMIT_LEVELS = Set.of("COUNTY", "PLACE");
    /** R residential, C commercial and other non-residential. */
    public static final Set<String> RESIDENTIAL_COMMERCIAL = Set.of("R", "C");
    /** Building sizes of the Census Building Permits Survey, in column order. */
    public static final List<String> PERMIT_SIZES = List.of("1_unit", "2_units", "3_4_units", "5_plus_units");

    private static final Pattern PLACE_GEOID = Pattern.compile("\\d{7}");
    private static final Pattern STATE_CODE = Pattern.compile("[A-Z]{2}");
    private static final Pattern AGENCY_ORI = Pattern.compile("[A-Z]{2}[A-Z0-9]{7}");
    /** Upper-case words joined by '_', e.g. MIAMI_DADE_COUNTY. */
    private static final Pattern SOURCE_KEY = Pattern.compile("[A-Z0-9]+(_[A-Z0-9]+)*");
    private static final Pattern ZIP = Pattern.compile("\\d{5}");

    private MapOverlayReferenceRows() {
    }

    /** FBI NIBRS incidents of one city police agency in one year (table {@code place_crime_rates}). */
    static final class PlaceCrimeRates implements RowMapper {
        private static final List<Column> COLUMNS = columnList("source_row", "integer", "place_geoid", "text",
            "state_code", "text", "data_year", "integer", "agency_ori", "text", "agency_name", "text",
            "population", "integer", "months_reported", "smallint", "incident_count", "integer",
            "person_offense_count", "integer", "property_offense_count", "integer", "society_offense_count", "integer",
            "source_url", "text");
        private final String stateFips;

        PlaceCrimeRates(String stateFips) { this.stateFips = stateFips; }

        @Override public List<Column> columns() { return COLUMNS; }

        @Override
        public List<String> map(CSVRecord r) {
            String geoid = placeGeoid(required(r.get("place_geoid"), "place_geoid"), stateFips, "place_geoid");
            String stateCode = stateCode(r.get("state_code"));
            String year = range(required(integer(r.get("data_year"), "data_year"), "data_year"), 1990, 2100,
                "data_year");
            String ori = required(r.get("agency_ori"), "agency_ori");
            if (!AGENCY_ORI.matcher(ori).matches()) {
                throw new IllegalArgumentException(
                    "agency_ori must be a 9-character FBI agency id such as FL0130600, not " + ori);
            }
            String population = range(required(integer(r.get("population"), "population"), "population"), 1,
                Integer.MAX_VALUE, "population");
            String months = range(required(integer(r.get("months_reported"), "months_reported"), "months_reported"), 1,
                12, "months_reported");
            return values(r.getRecordNumber(), geoid, stateCode, year, ori,
                limit(required(r.get("agency_name"), "agency_name"), 160, "agency_name"), population, months,
                count(r.get("incident_count"), "incident_count"),
                count(r.get("person_offense_count"), "person_offense_count"),
                count(r.get("property_offense_count"), "property_offense_count"),
                count(r.get("society_offense_count"), "society_offense_count"),
                limit(required(r.get("source_url"), "source_url"), 500, "source_url"));
        }
    }

    /** Census Building Permits Survey figures of one county or permit-issuing place for one month. */
    static final class BuildingPermits implements RowMapper {
        private static final List<Column> COLUMNS;

        static {
            String[] pairs = new String[2 * (8 + 3 * PERMIT_SIZES.size() + 2)];
            int i = 0;
            for (String name : List.of("source_row", "geography_level", "geography_key", "state_fips", "county_fips5",
                    "place_geoid", "name", "period_month")) {
                pairs[i++] = name;
                pairs[i++] = switch (name) {
                    case "source_row" -> "integer";
                    case "period_month" -> "date";
                    default -> "text";
                };
            }
            for (String size : PERMIT_SIZES) {
                pairs[i++] = "buildings_" + size;
                pairs[i++] = "integer";
                pairs[i++] = "units_" + size;
                pairs[i++] = "integer";
                pairs[i++] = "value_" + size;
                pairs[i++] = "bigint";
            }
            pairs[i++] = "imputed";
            pairs[i++] = "boolean";
            pairs[i++] = "source_file";
            pairs[i] = "text";
            COLUMNS = columnList(pairs);
        }

        private final String stateFips;

        BuildingPermits(String stateFips) { this.stateFips = stateFips; }

        @Override public List<Column> columns() { return COLUMNS; }

        @Override
        public List<String> map(CSVRecord r) {
            String level = required(oneOf(r.get("geography_level"), PERMIT_LEVELS, "geography_level"),
                "geography_level");
            String state = required(r.get("state_fips"), "state_fips");
            if (!state.equals(stateFips)) {
                throw new IllegalArgumentException(
                    "state_fips " + state + " is not the state " + stateFips + " of this import");
            }
            String county = countyFips(r.get("county_fips5"), stateFips);
            String key = limit(required(r.get("geography_key"), "geography_key"), 20, "geography_key");
            if (level.equals("COUNTY") && !key.equals(county)) {
                throw new IllegalArgumentException(
                    "a COUNTY row's geography_key must be its county_fips5 " + county + ", not " + key);
            }
            String place = text(r.get("place_geoid"));
            if (place != null) {
                if (level.equals("COUNTY")) throw new IllegalArgumentException("a COUNTY row has no place_geoid");
                placeGeoid(place, stateFips, "place_geoid");
            }
            LocalDate month = date(required(r.get("period_month"), "period_month"), "period_month");
            if (month.getDayOfMonth() != 1) {
                throw new IllegalArgumentException("period_month must be the first day of its month, not " + month);
            }
            String[] figures = new String[3 * PERMIT_SIZES.size()];
            int i = 0;
            for (String size : PERMIT_SIZES) {
                figures[i++] = count(r.get("buildings_" + size), "buildings_" + size);
                figures[i++] = count(r.get("units_" + size), "units_" + size);
                figures[i++] = amount(r.get("value_" + size), "value_" + size);
            }
            String[] all = new String[7 + figures.length + 2];
            all[0] = level;
            all[1] = key;
            all[2] = state;
            all[3] = county;
            all[4] = place;
            all[5] = limit(required(r.get("name"), "name"), 160, "name");
            all[6] = month.toString();
            System.arraycopy(figures, 0, all, 7, figures.length);
            all[7 + figures.length] = required(bool(r.get("imputed"), "imputed"), "imputed");
            all[8 + figures.length] = limit(text(r.get("source_file")), 200, "source_file");
            return values(r.getRecordNumber(), all);
        }
    }

    /** One building permit of an issuing authority; people's names are not part of the file. */
    static final class DevelopmentPermits implements RowMapper {
        private static final List<Column> COLUMNS = columnList("source_row", "integer", "source_key", "text",
            "permit_number", "text", "county_fips5", "text", "folio", "text", "issued_on", "date", "applied_on", "date",
            "permit_type", "text", "application_type", "text", "is_new_construction", "boolean",
            "residential_commercial", "text", "proposed_use_code", "integer", "proposed_use", "text",
            "work_description", "text", "estimated_value", "numeric", "square_feet", "integer", "units", "integer",
            "floors", "integer", "address", "text", "city", "text", "completed_on", "date", "source_url", "text");
        private final String stateFips;

        DevelopmentPermits(String stateFips) { this.stateFips = stateFips; }

        @Override public List<Column> columns() { return COLUMNS; }

        @Override
        public List<String> map(CSVRecord r) {
            String estimated = number(r.get("estimated_value"), "estimated_value");
            if (estimated != null && new BigDecimal(estimated).signum() < 0) {
                throw new IllegalArgumentException("estimated_value must not be negative, not " + estimated);
            }
            if (estimated != null && new BigDecimal(estimated).compareTo(new BigDecimal("999999999999.99")) > 0) {
                throw new IllegalArgumentException("estimated_value is too large: " + estimated);
            }
            return values(r.getRecordNumber(), sourceKey(r.get("source_key")),
                limit(required(r.get("permit_number"), "permit_number"), 30, "permit_number"),
                countyFips(r.get("county_fips5"), stateFips), limit(text(r.get("folio")), 30, "folio"),
                date(required(r.get("issued_on"), "issued_on"), "issued_on").toString(),
                optionalDate(r.get("applied_on"), "applied_on"), limit(text(r.get("permit_type")), 20, "permit_type"),
                limit(required(r.get("application_type"), "application_type"), 80, "application_type"),
                required(bool(r.get("is_new_construction"), "is_new_construction"), "is_new_construction"),
                oneOf(r.get("residential_commercial"), RESIDENTIAL_COMMERCIAL, "residential_commercial"),
                integer(r.get("proposed_use_code"), "proposed_use_code"),
                limit(text(r.get("proposed_use")), 120, "proposed_use"),
                limit(text(r.get("work_description")), 500, "work_description"), estimated,
                optionalCount(r.get("square_feet"), "square_feet"), optionalCount(r.get("units"), "units"),
                optionalCount(r.get("floors"), "floors"), limit(text(r.get("address")), 200, "address"),
                limit(text(r.get("city")), 80, "city"), optionalDate(r.get("completed_on"), "completed_on"),
                limit(required(r.get("source_url"), "source_url"), 500, "source_url"));
        }
    }

    /** One transit stop or station, a point from longitude and latitude. */
    static final class TransitStops implements RowMapper {
        private static final List<Column> COLUMNS = columnList("source_row", "integer", "source_key", "text",
            "mode", "text", "source_stop_id", "text", "name", "text", "county_fips5", "text", "municipality", "text",
            "zip", "text", "is_active", "boolean", "wheelchair_accessible", "boolean", "shelters", "smallint",
            "benches", "smallint", "longitude", "double precision", "latitude", "double precision",
            "source_url", "text");
        private final String stateFips;

        TransitStops(String stateFips) { this.stateFips = stateFips; }

        @Override public List<Column> columns() { return COLUMNS; }

        @Override
        public List<String> map(CSVRecord r) {
            String zip = text(r.get("zip"));
            if (zip != null && !ZIP.matcher(zip).matches()) {
                throw new IllegalArgumentException("zip must be five digits, not " + zip);
            }
            String shelters = optionalCount(r.get("shelters"), "shelters");
            String benches = optionalCount(r.get("benches"), "benches");
            if ((shelters != null && Long.parseLong(shelters) > Short.MAX_VALUE)
                    || (benches != null && Long.parseLong(benches) > Short.MAX_VALUE)) {
                throw new IllegalArgumentException("shelters and benches must be below " + Short.MAX_VALUE);
            }
            return values(r.getRecordNumber(), sourceKey(r.get("source_key")), mode(r.get("mode")),
                limit(required(r.get("source_stop_id"), "source_stop_id"), 40, "source_stop_id"),
                limit(required(r.get("name"), "name"), 160, "name"), countyFips(r.get("county_fips5"), stateFips),
                limit(text(r.get("municipality")), 80, "municipality"), zip,
                required(bool(r.get("is_active"), "is_active"), "is_active"),
                bool(r.get("wheelchair_accessible"), "wheelchair_accessible"), shelters, benches,
                required(coordinate(r.get("longitude"), 180, "longitude"), "longitude"),
                required(coordinate(r.get("latitude"), 90, "latitude"), "latitude"),
                limit(required(r.get("source_url"), "source_url"), 500, "source_url"));
        }
    }

    /** One transit route or rail line, a LINESTRING or MULTILINESTRING in WGS 84. */
    static final class TransitRoutes implements RowMapper {
        private static final List<Column> COLUMNS = columnList("source_row", "integer", "source_key", "text",
            "mode", "text", "source_route_id", "text", "short_name", "text", "name", "text", "county_fips5", "text",
            "geom_wkt", "text", "source_url", "text");
        private final String stateFips;

        TransitRoutes(String stateFips) { this.stateFips = stateFips; }

        @Override public List<Column> columns() { return COLUMNS; }

        @Override
        public List<String> map(CSVRecord r) {
            return values(r.getRecordNumber(), sourceKey(r.get("source_key")), mode(r.get("mode")),
                limit(required(r.get("source_route_id"), "source_route_id"), 40, "source_route_id"),
                limit(text(r.get("short_name")), 20, "short_name"), limit(required(r.get("name"), "name"), 160, "name"),
                countyFips(r.get("county_fips5"), stateFips), lineWkt(r.get("geom_wkt")),
                limit(required(r.get("source_url"), "source_url"), 500, "source_url"));
        }
    }

    /** A 7-digit Census place GEOID of the state of the import. */
    static String placeGeoid(String value, String stateFips, String column) {
        if (!PLACE_GEOID.matcher(value).matches() || !value.startsWith(stateFips)) {
            throw new IllegalArgumentException(
                column + " " + value + " is not a 7-digit place of the state " + stateFips);
        }
        return value;
    }

    /** A yyyy-MM-dd date. */
    static LocalDate date(String value, String column) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException(column + " must be a yyyy-MM-dd date, not " + value);
        }
    }

    /** A yyyy-MM-dd date; empty is unknown. */
    static String optionalDate(String value, String column) {
        String text = text(value);
        return text == null ? null : date(text, column).toString();
    }

    /** Upper-case words joined by '_', at most 40 characters, e.g. MIAMI_DADE_DTPW. */
    static String sourceKey(String value) {
        String key = required(value, "source_key");
        if (!SOURCE_KEY.matcher(key).matches() || key.length() > 40) {
            throw new IllegalArgumentException(
                "source_key must be upper-case words joined by '_', e.g. MIAMI_DADE_COUNTY, not " + key);
        }
        return key;
    }

    /** LINESTRING or MULTILINESTRING WKT, checked only for its shape (PostGIS parses it). */
    static String lineWkt(String value) {
        String text = required(value, "geom_wkt");
        String head = text.substring(0, Math.min(text.length(), 16)).toUpperCase(Locale.ROOT);
        if (!(head.startsWith("LINESTRING") || head.startsWith("MULTILINESTRING")) || !text.endsWith(")")) {
            throw new IllegalArgumentException("geom_wkt must be a WKT LINESTRING or MULTILINESTRING");
        }
        return text;
    }

    private static String stateCode(String value) {
        String code = required(value, "state_code");
        if (!STATE_CODE.matcher(code).matches()) {
            throw new IllegalArgumentException("state_code must be two capital letters, not " + code);
        }
        return code;
    }

    private static String mode(String value) {
        return required(oneOf(value, TRANSIT_MODES, "mode"), "mode");
    }

    /** A required whole number from 0 that fits an integer column. */
    private static String count(String value, String column) {
        return range(required(integer(value, column), column), 0, Integer.MAX_VALUE, column);
    }

    /** A whole number from 0 that fits an integer column; empty is unknown. */
    private static String optionalCount(String value, String column) {
        String number = integer(value, column);
        return number == null ? null : range(number, 0, Integer.MAX_VALUE, column);
    }

    /** A required amount of dollars from 0 (bigint column). */
    private static String amount(String value, String column) {
        String number = required(integer(value, column), column);
        if (number.startsWith("-")) throw new IllegalArgumentException(column + " must not be negative, not " + number);
        return number;
    }

    private static String range(String number, long min, long max, String column) {
        long value = Long.parseLong(number);
        if (value < min || value > max) {
            throw new IllegalArgumentException(column + " must be between " + min + " and " + max + ", not " + number);
        }
        return number;
    }

    private static String limit(String value, int length, String column) {
        if (value != null && value.length() > length) {
            throw new IllegalArgumentException(column + " is longer than " + length + " characters");
        }
        return value;
    }
}
