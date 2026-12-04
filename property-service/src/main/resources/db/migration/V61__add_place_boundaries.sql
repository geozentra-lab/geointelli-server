-- SCRUM-209 (part A): city, town, village and census-designated-place boundaries for the "cities" map layer.
-- Source: US Census Bureau cartographic boundary files "Places" (cb_<year>_<state>_place_500k, public domain),
-- loaded one state per file with the SCRUM-201 COPY loader and logged in reference_dataset_loads (V42).
-- PostgreSQL + PostGIS only. See docs/boundary-map-layers.md.
-- Apply by hand in ONE transaction (psql -1 -f ...). Adds one table; changes no existing table or row.
--
-- A Census "place" is either an incorporated municipality (city, town, village: a real local government) or a
-- census designated place (CDP: a named community inside the unincorporated county, such as Kendall). Both are
-- stored, and place_type / incorporated say which, so a CDP is never presented as a city.

CREATE TABLE place_boundaries (
    id BIGSERIAL PRIMARY KEY,
    -- Census GEOID: state FIPS (2) + place FIPS (5). Stable source identifier; rows are upserted on it.
    geoid CHAR(7) NOT NULL,
    state_fips CHAR(2) NOT NULL,
    state_code CHAR(2) NOT NULL,
    name VARCHAR(120) NOT NULL,
    -- Census NAMELSAD, the name with its kind: "Miami city", "Kendall CDP".
    full_name VARCHAR(160) NOT NULL,
    place_type VARCHAR(10) NOT NULL,
    incorporated BOOLEAN NOT NULL,
    -- Five-digit FIPS codes of the counties the place lies in (most places lie in one; some cross a county line).
    county_fips5s VARCHAR(5)[] NOT NULL,
    land_area_m2 BIGINT,
    water_area_m2 BIGINT,
    geom geometry(MultiPolygon, 4326) NOT NULL,
    source VARCHAR(300) NOT NULL,
    source_url VARCHAR(500) NOT NULL,
    vintage VARCHAR(20) NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    loaded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_place_boundaries_geoid UNIQUE (geoid),
    CONSTRAINT ck_place_boundaries_geoid CHECK (geoid ~ '^[0-9]{7}$' AND left(geoid, 2) = state_fips),
    CONSTRAINT ck_place_boundaries_state_code CHECK (state_code ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_place_boundaries_type CHECK (place_type IN ('CITY', 'TOWN', 'VILLAGE', 'CDP')),
    CONSTRAINT ck_place_boundaries_incorporated CHECK (incorporated = (place_type <> 'CDP')),
    CONSTRAINT ck_place_boundaries_counties CHECK (cardinality(county_fips5s) > 0),
    CONSTRAINT ck_place_boundaries_geom CHECK (NOT ST_IsEmpty(geom))
);

CREATE INDEX idx_place_boundaries_geom ON place_boundaries USING GIST (geom);
CREATE INDEX idx_place_boundaries_state ON place_boundaries (state_fips);
CREATE INDEX idx_place_boundaries_counties ON place_boundaries USING GIN (county_fips5s);
