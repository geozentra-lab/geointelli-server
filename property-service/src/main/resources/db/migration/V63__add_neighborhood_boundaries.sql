-- SCRUM-209 (part C): official city neighborhood boundaries for the "neighborhoods" map layer, loaded one source
-- file per job with the SCRUM-201 COPY loader and logged in reference_dataset_loads (V42). PostgreSQL + PostGIS only.
-- See docs/boundary-map-layers.md.
-- Apply by hand in ONE transaction (psql -1 -f ...). Adds one table; changes no existing table or row.
--
-- Only neighborhoods published by a city as its own polygons are stored (first sources: the City of Miami and the
-- City of Orlando). Nothing is derived from property records, ZIP codes or census tracts, and a neighborhood
-- association layer is not a neighborhood layer. Coverage is exactly the loaded sources: an area outside them has
-- no neighborhood data. Several sources can coexist; a re-import replaces only the rows of its own source.

CREATE TABLE neighborhood_boundaries (
    id BIGSERIAL PRIMARY KEY,
    -- The source, e.g. miami-city, and the source's own id of the neighborhood: together the stable identifier.
    source_key VARCHAR(40) NOT NULL,
    source_feature_id VARCHAR(64) NOT NULL,
    name VARCHAR(200) NOT NULL,
    state_fips CHAR(2) NOT NULL,
    state_code CHAR(2) NOT NULL,
    -- Five-digit FIPS codes of the counties the neighborhood lies in.
    county_fips5s VARCHAR(5)[] NOT NULL,
    -- The city publishing the source, and its Census place GEOID (place_boundaries.geoid).
    municipality VARCHAR(120) NOT NULL,
    municipality_geoid CHAR(7),
    land_area_m2 BIGINT,
    geom geometry(MultiPolygon, 4326) NOT NULL,
    source VARCHAR(300) NOT NULL,
    source_url VARCHAR(500) NOT NULL,
    vintage VARCHAR(20) NOT NULL,
    source_file VARCHAR(200) NOT NULL,
    loaded_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_neighborhood_boundaries_source_feature UNIQUE (source_key, source_feature_id),
    CONSTRAINT ck_neighborhood_boundaries_source_key CHECK (source_key ~ '^[a-z0-9]+(-[a-z0-9]+)*$'),
    CONSTRAINT ck_neighborhood_boundaries_state CHECK (state_fips ~ '^[0-9]{2}$' AND state_code ~ '^[A-Z]{2}$'),
    CONSTRAINT ck_neighborhood_boundaries_municipality CHECK (municipality_geoid IS NULL
        OR (municipality_geoid ~ '^[0-9]{7}$' AND left(municipality_geoid, 2) = state_fips)),
    CONSTRAINT ck_neighborhood_boundaries_counties CHECK (cardinality(county_fips5s) > 0),
    CONSTRAINT ck_neighborhood_boundaries_geom CHECK (NOT ST_IsEmpty(geom))
);

CREATE INDEX idx_neighborhood_boundaries_geom ON neighborhood_boundaries USING GIST (geom);
CREATE INDEX idx_neighborhood_boundaries_state ON neighborhood_boundaries (state_fips);
CREATE INDEX idx_neighborhood_boundaries_counties ON neighborhood_boundaries USING GIN (county_fips5s);
