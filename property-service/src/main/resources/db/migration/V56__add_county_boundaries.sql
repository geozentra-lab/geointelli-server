-- SCRUM-208: county boundaries. Adds the county outline next to the FIPS code that V42 added, so a county can be
-- drawn on a map. The rows themselves (every county with its polygon) are inserted by V57. PostgreSQL + PostGIS
-- only. See docs/state-boundaries.md.
--
-- Safe to re-run: every statement checks first, so applying this file twice changes nothing.
-- Never edit this file once it is applied (Flyway checks its checksum): changes go in a new migration.

-- County outline in WGS 84 longitude/latitude, like every other geometry in this schema.
ALTER TABLE counties ADD COLUMN IF NOT EXISTS boundary geometry(MultiPolygon, 4326);

-- Where the outline comes from and which release, for example
-- 'US Census Bureau cartographic boundary file cb_2024_us_county_20m' and '2024'.
ALTER TABLE counties ADD COLUMN IF NOT EXISTS boundary_source VARCHAR(200);
ALTER TABLE counties ADD COLUMN IF NOT EXISTS boundary_vintage VARCHAR(20);

-- Spatial index: "which county contains this point / intersects this map view".
CREATE INDEX IF NOT EXISTS idx_counties_boundary ON counties USING GIST (boundary);

-- Counties of one state, read by the county boundaries endpoint.
CREATE INDEX IF NOT EXISTS idx_counties_state_id ON counties (state_id);
