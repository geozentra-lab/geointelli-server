-- SCRUM-219: place-name index behind the unified map search (GET /api/search/suggest). One row per state, county,
-- city or census designated place, ZIP code area (Census ZCTA) and official neighborhood, with its label, its
-- normalized search text, its bounding box and whether we have properties there. PostgreSQL + PostGIS only; needs
-- pg_trgm (V26). See docs/unified-search.md.
-- Apply by hand in ONE transaction (psql -1 -f ...), after V56 to V63. Adds one function and one table; changes no
-- existing table or row.
--
-- The rows are not inserted here: the application rebuilds the table from states and counties (V56 to V59),
-- place_boundaries (V61), zcta_boundaries (V62) and neighborhood_boundaries (V63) one minute after it starts, then
-- once a day and after each places, ZCTA or neighborhoods import (PlaceSearchIndexService). A boundary table that does
-- not exist yet is skipped, so its place type is simply absent.
--
-- Safe to re-run: every statement checks first, so applying this file twice changes nothing.
-- Never edit this file once it is applied (Flyway checks its checksum): changes go in a new migration.

-- Search text of a place name or of a typed query, so both compare the same way: lower case, accents removed
-- (translate also covers upper-case letters when the database's ctype cannot lower them), apostrophes dropped,
-- "&" read as "and", every other run of punctuation or spaces turned into one space ("Miami-Dade" = "miami dade",
-- "St. Louis" = "st louis"), and the abbreviations St, Ft and Mt read as Saint, Fort and Mount.
CREATE OR REPLACE FUNCTION place_search_text(value text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    AS $$
SELECT btrim(
    regexp_replace(regexp_replace(regexp_replace(
        regexp_replace(
            regexp_replace(
                translate(lower(value),
                    'áàâäãåāéèêëēíìîïīóòôöõøōúùûüūñçýÁÀÂÄÃÅĀÉÈÊËĒÍÌÎÏĪÓÒÔÖÕØŌÚÙÛÜŪÑÇÝ''’',
                    'aaaaaaaeeeeeiiiiiooooooouuuuuncyaaaaaaaeeeeeiiiiiooooooouuuuuncy'),
                '&', ' and ', 'g'),
            '[^a-z0-9]+', ' ', 'g'),
        '\mst\M', 'saint', 'g'),
        '\mft\M', 'fort', 'g'),
        '\mmt\M', 'mount', 'g'))
$$;

CREATE TABLE IF NOT EXISTS place_search_index (
    -- STATE, COUNTY, CITY (cities, towns, villages and census designated places), ZIP or NEIGHBORHOOD.
    place_type VARCHAR(12) NOT NULL,
    -- Stable identifier of the place, also accepted by the other endpoints: the two-letter state code, the
    -- five-digit county FIPS code, the seven-digit Census place GEOID, the five-digit ZCTA, or the neighborhood id.
    place_id VARCHAR(20) NOT NULL,
    name VARCHAR(200) NOT NULL,
    -- What the dropdown shows, with the state: "Orange County, FL", "Kendall (community), FL", "33139 (Miami Beach, FL)".
    label VARCHAR(300) NOT NULL,
    state_code CHAR(2),
    -- Five-digit FIPS codes of the counties the place lies in; empty for a state.
    county_fips5s VARCHAR(5)[] NOT NULL DEFAULT '{}',
    -- place_search_text of the name; for a county also of the name with its kind ("orange county"), for a state of
    -- its two-letter code ("fl").
    search_name VARCHAR(200) NOT NULL,
    search_alt VARCHAR(200),
    -- Bounding box of the outline in WGS 84; null when the place has no outline.
    min_lng DOUBLE PRECISION,
    min_lat DOUBLE PRECISION,
    max_lng DOUBLE PRECISION,
    max_lat DOUBLE PRECISION,
    -- Approximate area in square kilometres (planar, corrected for latitude): orders places of equal relevance.
    area_km2 DOUBLE PRECISION,
    -- At least one of our properties lies in the place (a county or state: by county; any other place: a parcel
    -- whose interior point lies in the outline, as the property search filter).
    has_data BOOLEAN NOT NULL DEFAULT FALSE,
    -- The place's state has properties.
    state_has_data BOOLEAN NOT NULL DEFAULT FALSE,
    refreshed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_place_search_index PRIMARY KEY (place_type, place_id),
    CONSTRAINT ck_place_search_index_type CHECK (place_type IN ('STATE', 'COUNTY', 'CITY', 'ZIP', 'NEIGHBORHOOD'))
);

-- Trigram indexes: prefix ("mia%"), word ("% beach%") and typo-tolerant (<%) matches of the typed text.
-- fastupdate off: the rebuild inserts every row at once, and with the default the new entries wait in the GIN pending
-- list until autovacuum, which every search reads in full (measured on 71,000 rows: 540 ms instead of 1 ms per
-- keystroke). The rebuild takes about 15 seconds longer instead.
CREATE INDEX IF NOT EXISTS idx_place_search_index_name_trgm ON place_search_index USING GIN (search_name gin_trgm_ops)
    WITH (fastupdate = off);
CREATE INDEX IF NOT EXISTS idx_place_search_index_alt_trgm ON place_search_index USING GIN (search_alt gin_trgm_ops)
    WITH (fastupdate = off);
