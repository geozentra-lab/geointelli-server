-- SCRUM-209 (part B): ZIP code areas for the "zips" map layer: US Census Bureau ZIP Code Tabulation Areas (ZCTA,
-- cartographic boundary file cb_2020_us_zcta520_500k, public domain), loaded one state per file with the SCRUM-201
-- COPY loader and logged in reference_dataset_loads (V42). PostgreSQL + PostGIS only.
-- See docs/boundary-map-layers.md.
-- Apply by hand in ONE transaction (psql -1 -f ...). Adds one table; changes no existing table or row.
--
-- A ZCTA approximates a USPS ZIP code as an area; it is not an official USPS boundary (USPS publishes none), and a
-- ZIP used only for PO boxes or one building has no ZCTA. Each ZCTA belongs to one state, the one holding the
-- largest share of its area, so a ZCTA crossing a state line is stored once.

CREATE TABLE zcta_boundaries (
    id BIGSERIAL PRIMARY KEY,
    -- Five-digit ZCTA code, the same digits as the ZIP code. Stable source identifier; rows are upserted on it.
    zcta CHAR(5) NOT NULL,
    -- Primary state: the state holding the largest share of the ZCTA's area.
    state_fips CHAR(2) NOT NULL,
    state_code CHAR(2) NOT NULL,
    -- Five-digit FIPS codes of the counties the ZCTA lies in, in any state.
    county_fips5s VARCHAR(5)[] NOT NULL,
    land_area_m2 BIGINT,
    water_area_m2 BIGINT,
    geom geometry(MultiPolygon, 4326) NOT NULL,
    source VARCHAR(300) NOT NULL,
    source_url VARCHAR(500) NOT NULL,
    vintage VARCHAR(20) NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    loaded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_zcta_boundaries_zcta UNIQUE (zcta),
    CONSTRAINT ck_zcta_boundaries_zcta CHECK (zcta ~ '^[0-9]{5}$'),
    CONSTRAINT ck_zcta_boundaries_state CHECK (state_fips ~ '^[0-9]{2}$' AND state_code ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_zcta_boundaries_counties CHECK (cardinality(county_fips5s) > 0),
    CONSTRAINT ck_zcta_boundaries_geom CHECK (NOT ST_IsEmpty(geom))
);

CREATE INDEX idx_zcta_boundaries_geom ON zcta_boundaries USING GIST (geom);
CREATE INDEX idx_zcta_boundaries_state ON zcta_boundaries (state_fips);
CREATE INDEX idx_zcta_boundaries_counties ON zcta_boundaries USING GIN (county_fips5s);
