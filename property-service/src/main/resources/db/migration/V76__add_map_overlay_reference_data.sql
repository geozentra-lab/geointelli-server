-- Reference data for the three prototype map overlays that had no stored data: crime below county level, transit,
-- and future development. Each table is loaded from its own source file with the reference-data COPY loader and
-- every load is logged in reference_dataset_loads (V42). The county level of the crime overlay is not stored here:
-- it is read from county_crime_scores (V54/V55).
-- PostgreSQL + PostGIS only. See docs/map-overlay-reference-data.md.
-- Apply by hand in ONE transaction (psql -1 -f ...), after V42 (counties.fips_code) and V61 (place_boundaries).
-- Adds five tables; changes no existing table or row.
--
-- Disk space: about 55 MB once Florida and Miami-Dade are loaded: development_permits about 36 MB with its indexes
-- (about 78,000 Miami-Dade new-construction permits since 2020; repairs and alterations are not stored), the four
-- other tables under 20 MB together.

-- 1. Crime per city (FBI Crime Data Explorer, NIBRS files per police agency). One row per city police agency and
--    year, linked to the Census place the agency serves. County sheriffs, universities and state agencies are not
--    stored: their area is not a city.
CREATE TABLE place_crime_rates (
    id BIGSERIAL PRIMARY KEY,
    -- Census place the agency serves (place_boundaries.geoid: state FIPS + place FIPS). A row only describes its place
    -- on the map, so a places reload that drops the place drops its rows; a new crime file naming that place is
    -- refused until the place is loaded again.
    place_geoid CHAR(7) NOT NULL REFERENCES place_boundaries (geoid) ON DELETE CASCADE,
    state_code CHAR(2) NOT NULL,
    data_year INTEGER NOT NULL,
    -- FBI originating agency identifier, e.g. FL0010100
    agency_ori VARCHAR(9) NOT NULL,
    agency_name VARCHAR(160) NOT NULL,
    -- Residents the agency serves, as the FBI gives it for that year
    population INTEGER NOT NULL,
    -- Months of the year the agency reported (an agency that reported part of the year is not compared to a full year)
    months_reported SMALLINT NOT NULL,
    incident_count INTEGER NOT NULL,
    -- Offenses by FBI crime category (one incident can hold several offenses)
    person_offense_count INTEGER NOT NULL,
    property_offense_count INTEGER NOT NULL,
    society_offense_count INTEGER NOT NULL,
    -- Incidents per 1,000 residents
    incidents_per_1000 NUMERIC(10, 2) GENERATED ALWAYS AS (round(incident_count * 1000.0 / population, 2)) STORED,
    source VARCHAR(300) NOT NULL,
    source_url VARCHAR(500) NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    loaded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_place_crime_rates_agency_year UNIQUE (agency_ori, data_year),
    CONSTRAINT ck_place_crime_rates_state_code CHECK (state_code ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_place_crime_rates_year CHECK (data_year BETWEEN 1990 AND 2100),
    CONSTRAINT ck_place_crime_rates_population CHECK (population > 0),
    CONSTRAINT ck_place_crime_rates_months CHECK (months_reported BETWEEN 1 AND 12),
    CONSTRAINT ck_place_crime_rates_counts CHECK (incident_count >= 0 AND person_offense_count >= 0
        AND property_offense_count >= 0 AND society_offense_count >= 0)
);

CREATE INDEX idx_place_crime_rates_place_year ON place_crime_rates (place_geoid, data_year DESC);

-- 2. New housing authorized by building permits (US Census Bureau Building Permits Survey), per month, for each county
--    and each permit-issuing place. A place row is a jurisdiction of the survey: a city, town or village (place_geoid
--    set when it is a Census place we hold) or the unincorporated part of a county (place_geoid NULL).
CREATE TABLE building_permit_counts (
    id BIGSERIAL PRIMARY KEY,
    geography_level VARCHAR(6) NOT NULL,
    -- County: its five-digit FIPS code; place: the survey's own place identifier
    geography_key VARCHAR(20) NOT NULL,
    state_fips CHAR(2) NOT NULL,
    county_fips5 CHAR(5) NOT NULL,
    -- The Census place of a PLACE row; a places reload that drops the place unlinks the row (NULL, like an
    -- unincorporated area) and keeps its figures in the county's survey.
    place_geoid CHAR(7) REFERENCES place_boundaries (geoid) ON DELETE SET NULL,
    name VARCHAR(160) NOT NULL,
    -- First day of the month the permits were issued in
    period_month DATE NOT NULL,
    -- Buildings, housing units and construction value in US dollars, by building size
    buildings_1_unit INTEGER NOT NULL,
    units_1_unit INTEGER NOT NULL,
    value_1_unit BIGINT NOT NULL,
    buildings_2_units INTEGER NOT NULL,
    units_2_units INTEGER NOT NULL,
    value_2_units BIGINT NOT NULL,
    buildings_3_4_units INTEGER NOT NULL,
    units_3_4_units INTEGER NOT NULL,
    value_3_4_units BIGINT NOT NULL,
    buildings_5_plus_units INTEGER NOT NULL,
    units_5_plus_units INTEGER NOT NULL,
    value_5_plus_units BIGINT NOT NULL,
    units_total INTEGER GENERATED ALWAYS AS
        (units_1_unit + units_2_units + units_3_4_units + units_5_plus_units) STORED,
    value_total BIGINT GENERATED ALWAYS AS
        (value_1_unit + value_2_units + value_3_4_units + value_5_plus_units) STORED,
    -- The Census estimated the figures (all or part of them) because the permit office sent no report that month
    imputed BOOLEAN NOT NULL,
    source VARCHAR(300) NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    loaded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_building_permit_counts UNIQUE (geography_level, geography_key, period_month),
    CONSTRAINT ck_building_permit_counts_level CHECK (geography_level IN ('COUNTY', 'PLACE')),
    CONSTRAINT ck_building_permit_counts_county CHECK (county_fips5 ~ '^[0-9]{5}$'
        AND left(county_fips5, 2) = state_fips),
    CONSTRAINT ck_building_permit_counts_key CHECK (geography_level = 'PLACE' OR geography_key = county_fips5),
    CONSTRAINT ck_building_permit_counts_place CHECK (place_geoid IS NULL
        OR (geography_level = 'PLACE' AND left(place_geoid, 2) = state_fips)),
    CONSTRAINT ck_building_permit_counts_month CHECK (extract(day FROM period_month) = 1),
    CONSTRAINT ck_building_permit_counts_values CHECK (buildings_1_unit >= 0 AND units_1_unit >= 0
        AND value_1_unit >= 0 AND buildings_2_units >= 0 AND units_2_units >= 0 AND value_2_units >= 0
        AND buildings_3_4_units >= 0 AND units_3_4_units >= 0 AND value_3_4_units >= 0
        AND buildings_5_plus_units >= 0 AND units_5_plus_units >= 0 AND value_5_plus_units >= 0)
);

CREATE INDEX idx_building_permit_counts_county ON building_permit_counts (county_fips5, period_month);
CREATE INDEX idx_building_permit_counts_place ON building_permit_counts (place_geoid, period_month)
    WHERE place_geoid IS NOT NULL;

-- 3. Building permits of one issuing authority (first: Miami-Dade County), each placed on the map through its folio.
--    People's names in the source (owner, contractor, architect) are never stored.
CREATE TABLE development_permits (
    id BIGSERIAL PRIMARY KEY,
    -- Who issued the permit, e.g. MIAMI_DADE_COUNTY
    source_key VARCHAR(40) NOT NULL,
    permit_number VARCHAR(30) NOT NULL,
    county_fips5 CHAR(5) NOT NULL,
    folio VARCHAR(30),
    -- The property with that folio in that county when it is stored; its parcel places the permit
    property_id BIGINT REFERENCES properties (id) ON DELETE SET NULL,
    issued_on DATE NOT NULL,
    applied_on DATE,
    -- Source codes as given: permit type (BLDG...), application type (NEW, ALTER - INTERIOR...), proposed use
    permit_type VARCHAR(20),
    application_type VARCHAR(80) NOT NULL,
    -- NEW construction, as opposed to an alteration, repair, addition or demolition
    is_new_construction BOOLEAN NOT NULL,
    -- R residential, C commercial and other non-residential
    residential_commercial CHAR(1),
    proposed_use_code INTEGER,
    proposed_use VARCHAR(120),
    work_description VARCHAR(500),
    estimated_value NUMERIC(14, 2),
    square_feet INTEGER,
    units INTEGER,
    floors INTEGER,
    address VARCHAR(200),
    city VARCHAR(80),
    -- Certificate of occupancy or completion, when issued
    completed_on DATE,
    geom geometry(Point, 4326),
    source_url VARCHAR(500) NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    loaded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_development_permits_number UNIQUE (source_key, permit_number),
    CONSTRAINT ck_development_permits_county CHECK (county_fips5 ~ '^[0-9]{5}$'),
    CONSTRAINT ck_development_permits_kind CHECK (residential_commercial IS NULL
        OR residential_commercial IN ('R', 'C')),
    CONSTRAINT ck_development_permits_numbers CHECK ((estimated_value IS NULL OR estimated_value >= 0)
        AND (square_feet IS NULL OR square_feet >= 0) AND (units IS NULL OR units >= 0)
        AND (floors IS NULL OR floors >= 0))
);

CREATE INDEX idx_development_permits_geom ON development_permits USING GIST (geom);
CREATE INDEX idx_development_permits_county_issued ON development_permits (county_fips5, issued_on DESC);
CREATE INDEX idx_development_permits_property ON development_permits (property_id) WHERE property_id IS NOT NULL;

-- 4. Transit stops and stations of one transit source (first: Miami-Dade DTPW bus stops, Metrorail and Metromover
--    stations).
CREATE TABLE transit_stops (
    id BIGSERIAL PRIMARY KEY,
    -- Who publishes the stops, e.g. MIAMI_DADE_DTPW
    source_key VARCHAR(40) NOT NULL,
    mode VARCHAR(16) NOT NULL,
    source_stop_id VARCHAR(40) NOT NULL,
    name VARCHAR(160) NOT NULL,
    county_fips5 CHAR(5) NOT NULL,
    municipality VARCHAR(80),
    zip CHAR(5),
    -- Whether the stop is in service (the source keeps closed stops)
    is_active BOOLEAN NOT NULL,
    wheelchair_accessible BOOLEAN,
    shelters SMALLINT,
    benches SMALLINT,
    geom geometry(Point, 4326) NOT NULL,
    source_url VARCHAR(500) NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    loaded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_transit_stops UNIQUE (source_key, mode, source_stop_id),
    CONSTRAINT ck_transit_stops_mode CHECK (mode IN ('BUS', 'METRORAIL', 'METROMOVER', 'COMMUTER_RAIL')),
    CONSTRAINT ck_transit_stops_county CHECK (county_fips5 ~ '^[0-9]{5}$'),
    CONSTRAINT ck_transit_stops_zip CHECK (zip IS NULL OR zip ~ '^[0-9]{5}$'),
    CONSTRAINT ck_transit_stops_amenities CHECK ((shelters IS NULL OR shelters >= 0)
        AND (benches IS NULL OR benches >= 0))
);

CREATE INDEX idx_transit_stops_geom ON transit_stops USING GIST (geom);
CREATE INDEX idx_transit_stops_county ON transit_stops (county_fips5);

-- 5. Transit lines of one transit source: one row per bus route or rail line, its pieces merged into one shape.
CREATE TABLE transit_routes (
    id BIGSERIAL PRIMARY KEY,
    source_key VARCHAR(40) NOT NULL,
    mode VARCHAR(16) NOT NULL,
    source_route_id VARCHAR(40) NOT NULL,
    -- Short public name, e.g. 100; full name, e.g. DOWNTOWN-AVENTURA MALL VIA MIABEACH
    short_name VARCHAR(20),
    name VARCHAR(160) NOT NULL,
    county_fips5 CHAR(5) NOT NULL,
    geom geometry(MultiLineString, 4326) NOT NULL,
    source_url VARCHAR(500) NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    loaded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_transit_routes UNIQUE (source_key, mode, source_route_id),
    CONSTRAINT ck_transit_routes_mode CHECK (mode IN ('BUS', 'METRORAIL', 'METROMOVER', 'COMMUTER_RAIL')),
    CONSTRAINT ck_transit_routes_county CHECK (county_fips5 ~ '^[0-9]{5}$'),
    CONSTRAINT ck_transit_routes_geom CHECK (NOT ST_IsEmpty(geom))
);

CREATE INDEX idx_transit_routes_geom ON transit_routes USING GIST (geom);
CREATE INDEX idx_transit_routes_county ON transit_routes (county_fips5);
