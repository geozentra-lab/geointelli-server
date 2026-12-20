-- SCRUM-225: indexes behind the search of a whole state county by county (GET /api/properties/search, see
-- docs/property-search-total.md, "A state searched county by county"). A state's page is read in each of its counties
-- in the requested order, then merged; these indexes give each county its rows already in that order, so neither a
-- whole-state sort (Florida: 11 million rows) nor a rare filter such as 20+ bedrooms reads the whole table.
--
-- The ID order of a county uses idx_backfill_properties_county_id (county_id, id). It already exists on RDS under
-- that name, but no earlier migration creates it: the first statement creates it on any other database and does
-- nothing on RDS (IF NOT EXISTS).
--
-- Then one index per sortable value: (county_id, value, id). A sort is read forwards (ascending) or backwards
-- (descending); equal values come by ID in the same direction, and properties without the value are read
-- separately, after the others. The year index uses the same expression as the search (a 4-digit year other than
-- 0000, else no value): keep both identical, or PostgreSQL cannot use it.
--
-- Disk: about 0.6 GB per index for 14.1 million properties (the existing (county_id, id) index is 539 MB), so about
-- 3 GB for the five new ones on RDS, plus temporary sort space while each one is built (roughly its own size). Check
-- the free storage of RDS first. A database without the (county_id, id) index needs about 0.54 GB more for it.
--
-- Apply by hand, statement by statement, WITHOUT a transaction (CREATE INDEX CONCURRENTLY cannot run inside one:
-- psql -f, never psql -1), with the account that owns the table, outside working hours. Each index is built while
-- the application keeps reading and writing properties. Safe to re-run: IF NOT EXISTS. If a build is interrupted,
-- the index is left INVALID: drop it (DROP INDEX CONCURRENTLY name) and run its statement again.
-- Never edit this file once it is applied (Flyway checks its checksum): changes go in a new migration.

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_backfill_properties_county_id
    ON properties (county_id, id);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_properties_county_bedrooms_id
    ON properties (county_id, bedroom_count, id);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_properties_county_bathrooms_id
    ON properties (county_id, bathroom_count, id);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_properties_county_living_area_id
    ON properties (county_id, building_heated_area, id);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_properties_county_lot_size_id
    ON properties (county_id, lot_size, id);

CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_properties_county_year_built_id
    ON properties (county_id, (CASE WHEN character_length(btrim(year_built)) = 4
        AND regexp_replace(btrim(year_built), '^[0-9]{4}$', '') = ''
        AND btrim(year_built) <> '0000' THEN btrim(year_built) ELSE NULL END), id);
