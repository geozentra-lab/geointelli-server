-- County subdivisions: Connecticut towns now, and later the towns, cities, boroughs and townships of other states.
-- PostgreSQL only. Schema only: the county types and the towns are loaded afterwards from CSV files.
-- Apply by hand in ONE transaction, after V59 (which loads every county):
--     psql -1 -v ON_ERROR_STOP=1 -f V68__add_county_subdivisions.sql
-- Then V69, outside a transaction, before the first Connecticut property is imported.
--
-- Why a separate table: every existing query reads counties as "a county" (county lists, crime scores, flood and
-- environmental risk, opportunity scores, recorded sales, imports by county name or FIPS code). counties therefore
-- keeps one row per Census county or county-equivalent (3,144 rows), and county_subdivisions holds what is inside
-- them, each row pointing to its county (for Connecticut: its planning region). A borough or city that lies inside a
-- town also points to that town. Properties keep county_id and get subdivision_id for their town.
--
-- 1. counties.type: the Census kind of each county-level row. On RDS the column already exists (VARCHAR(10), COUNTY or
--    TOWN, added by hand); on other databases it is created here. Every row stays COUNTY until the types are loaded.
-- 2. county_subdivisions. Rules the CSV rows must follow:
--    - a town (TOWN, CITY, BOROUGH, TOWNSHIP or VILLAGE) is a Census county subdivision: 10-digit geoid, county_id set,
--      no parent_subdivision_id;
--    - a borough or city inside a town is a Census place: 7-digit geoid, county_id and parent_subdivision_id set.
--    Find county_id by the county's FIPS code (for a town: the first five digits of its geoid), never by id.
-- 3. properties.subdivision_id (empty for every existing row); its foreign key is validated by V69.
--
-- Never edit this file once it is applied: changes go in a new migration.

SET lock_timeout = '10s';   -- fail fast instead of waiting in line behind a long query on properties

-- 1. counties.type
ALTER TABLE counties DROP CONSTRAINT IF EXISTS ck_counties_type;
ALTER TABLE counties ADD COLUMN IF NOT EXISTS type VARCHAR(20) NOT NULL DEFAULT 'COUNTY';
ALTER TABLE counties ALTER COLUMN type TYPE VARCHAR(20);
ALTER TABLE counties ALTER COLUMN type SET DEFAULT 'COUNTY';
ALTER TABLE counties ALTER COLUMN type SET NOT NULL;
-- Fails if a row is TOWN: towns belong in county_subdivisions, not in counties.
ALTER TABLE counties ADD CONSTRAINT ck_counties_type CHECK (type IN (
    'COUNTY', 'PARISH', 'BOROUGH', 'CENSUS_AREA', 'CITY_AND_BOROUGH', 'MUNICIPALITY', 'CITY', 'DISTRICT', 'REGION'));

-- 2. county_subdivisions
CREATE TABLE county_subdivisions (
    id BIGSERIAL PRIMARY KEY,
    county_id BIGINT NOT NULL,
    parent_subdivision_id BIGINT,
    geoid VARCHAR(10) NOT NULL,
    name VARCHAR(120) NOT NULL,
    type VARCHAR(20) NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_county_subdivisions_county FOREIGN KEY (county_id) REFERENCES counties(id),
    CONSTRAINT fk_county_subdivisions_parent FOREIGN KEY (parent_subdivision_id) REFERENCES county_subdivisions(id),
    CONSTRAINT uq_county_subdivisions_geoid UNIQUE (geoid),
    CONSTRAINT ck_county_subdivisions_name CHECK (name = BTRIM(name) AND name <> ''),
    CONSTRAINT ck_county_subdivisions_type CHECK (type IN ('TOWN', 'CITY', 'BOROUGH', 'TOWNSHIP', 'VILLAGE')),
    -- a town is a Census county subdivision (10 digits) and has no parent town; a borough or city inside a town is a
    -- Census place (7 digits) and always names its town
    CONSTRAINT ck_county_subdivisions_level CHECK (
        (geoid ~ '^[0-9]{10}$' AND parent_subdivision_id IS NULL)
        OR (geoid ~ '^[0-9]{7}$' AND parent_subdivision_id IS NOT NULL))
);

CREATE INDEX idx_county_subdivisions_county ON county_subdivisions (county_id);
CREATE INDEX idx_county_subdivisions_parent ON county_subdivisions (parent_subdivision_id)
    WHERE parent_subdivision_id IS NOT NULL;

-- 3. properties.subdivision_id: adding an empty column is instant; NOT VALID skips the scan of every property while
--    properties is locked. V69 validates it without blocking writes.
ALTER TABLE properties ADD COLUMN subdivision_id BIGINT;
ALTER TABLE properties ADD CONSTRAINT fk_properties_subdivision
    FOREIGN KEY (subdivision_id) REFERENCES county_subdivisions(id) NOT VALID;
