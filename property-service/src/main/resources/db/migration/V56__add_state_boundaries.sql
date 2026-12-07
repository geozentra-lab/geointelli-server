-- SCRUM-208: state boundaries. Adds the state FIPS code and the state outline to states, so a state can be drawn
-- on a map and data can be limited to one state. The rows themselves (every state with its polygon) are inserted
-- by V57. PostgreSQL + PostGIS only. See docs/state-boundaries.md.
--
-- Safe to re-run: every statement checks first, so applying this file twice changes nothing.
-- Never edit this file once it is applied (Flyway checks its checksum): changes go in a new migration.

-- Two-digit state FIPS code (Florida = 12), the key that links a state to its county FIPS codes (counties.fips_code
-- starts with it).
ALTER TABLE states ADD COLUMN IF NOT EXISTS fips_code CHAR(2);

-- State outline in WGS 84 longitude/latitude, like every other geometry in this schema.
ALTER TABLE states ADD COLUMN IF NOT EXISTS boundary geometry(MultiPolygon, 4326);

-- Where the outline comes from and which release, for example
-- 'US Census Bureau cartographic boundary file cb_2024_us_state_20m' and '2024'.
ALTER TABLE states ADD COLUMN IF NOT EXISTS boundary_source VARCHAR(200);
ALTER TABLE states ADD COLUMN IF NOT EXISTS boundary_vintage VARCHAR(20);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_states_fips_code') THEN
        ALTER TABLE states ADD CONSTRAINT ck_states_fips_code CHECK (fips_code ~ '^[0-9]{2}$');
    END IF;
END $$;

-- One state per FIPS code; NULL is allowed until V57 fills it.
CREATE UNIQUE INDEX IF NOT EXISTS uq_states_fips_code ON states (fips_code);

-- Spatial index: "which state contains this point / intersects this map view".
CREATE INDEX IF NOT EXISTS idx_states_boundary ON states USING GIST (boundary);
