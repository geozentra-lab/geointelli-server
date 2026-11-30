-- SCRUM-207: County crime scores: one published figure per county and method version, read by the location endpoints and by
-- the crime block of a property. The figure covers the whole county; it is never the risk of one address.
--
-- A county without a published figure has no row (the API answers NO_DATA), never 0 or a low score.
-- A later calculated version is stored under its own method_version; the endpoints stay the same.
--
-- Apply by hand in ONE transaction (psql -1 -f ...), after V42 (counties.fips_code). Adds one table; changes no
-- existing table or row. IF NOT EXISTS: safe to apply again.
CREATE TABLE IF NOT EXISTS county_crime_scores (
    id BIGSERIAL PRIMARY KEY,
    county_id BIGINT NOT NULL REFERENCES counties(id),
    -- How the score was obtained
    method_version VARCHAR(32) NOT NULL CHECK (method_version = BTRIM(method_version) AND method_version <> ''),
    -- 0 to 100; a higher score means more reported crime
    score NUMERIC(5,2) NOT NULL CHECK (score BETWEEN 0 AND 100),
    -- The source's own value and its scale, when they differ from the score
    source_value NUMERIC(12,2) CHECK (source_value >= 0),
    source_scale VARCHAR(120),
    -- The source's own rating label (e.g. Low, High); NULL when it gives none, never computed here
    rating_label VARCHAR(60),
    source_name VARCHAR(255) NOT NULL CHECK (BTRIM(source_name) <> ''),
    source_url VARCHAR(500) NOT NULL CHECK (source_url ~ '^https?://'),
    -- Year the figures describe, and the day they were collected from the source
    data_year INTEGER NOT NULL CHECK (data_year BETWEEN 1900 AND 2100),
    collected_on DATE NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- A value without its scale cannot be read
    CONSTRAINT ck_county_crime_scores_source_scale CHECK ((source_value IS NULL) = (source_scale IS NULL)),
    -- One score per county and method; also the index used to read the score of a county
    CONSTRAINT uq_county_crime_scores_county_method UNIQUE (county_id, method_version)
);
