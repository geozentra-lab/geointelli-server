-- Amenities of each property (pool, spa, garage, fireplace, dock) for the amenity filters of the property search,
-- read from the extra features the county property appraiser publishes (extra_features.description).
-- Apply by hand in ONE transaction (psql -1 -f ...). Adds two tables; changes no existing table or row.
--
-- Both tables start empty. The application fills them (AmenityIndexServiceImpl): two minutes after it starts while
-- they are empty, and when an admin calls POST /api/admin/amenity-index/refresh. A fill replaces every row in one
-- transaction, so searches keep the previous rows until it commits; on RDS it takes about 5 minutes and writes about
-- 4.9 million property rows.
--
-- Rules of a fill:
-- * Only the features of the property's latest roll year count, so a pool removed years ago no longer shows. A
--   property whose features have no roll year uses all of them.
-- * The keyword rules are those of the Amenity enum (POOL counts, WHIRLPOOL alone does not, LOADING DOCK is no
--   dock...).
-- * county_amenity_coverage counts, per county, the properties showing each amenity and the properties with any
--   described feature. The search trusts "no pool" only in a county where enough properties show a pool
--   (search.amenities.min-county-share, 1 % by default); elsewhere a property without a pool row is unknown.

SET LOCAL lock_timeout = '10s';   -- the foreign keys lock properties and counties against writes until commit

-- One row per property and amenity it has. A property without the amenity has no row.
CREATE TABLE property_amenities (
    property_id BIGINT NOT NULL REFERENCES properties (id) ON DELETE CASCADE,
    amenity VARCHAR(20) NOT NULL,
    -- the roll year of the features showing it; NULL when they have none
    roll_year INTEGER,
    CONSTRAINT pk_property_amenities PRIMARY KEY (property_id, amenity),
    CONSTRAINT ck_property_amenities_amenity CHECK (amenity IN ('POOL', 'SPA', 'GARAGE', 'FIREPLACE', 'DOCK'))
);

-- "Which properties have a pool?": the primary key starts with property_id, so it cannot answer that.
CREATE INDEX idx_property_amenities_amenity ON property_amenities (amenity, property_id);

-- One row per county and amenity that at least one of its properties shows: about 250 rows.
CREATE TABLE county_amenity_coverage (
    county_id BIGINT NOT NULL REFERENCES counties (id) ON DELETE CASCADE,
    amenity VARCHAR(20) NOT NULL,
    -- properties of the county with a row of this amenity in property_amenities
    properties_showing INTEGER NOT NULL,
    -- properties of the county with at least one described extra feature, of any roll year
    properties_with_features INTEGER NOT NULL,
    computed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_county_amenity_coverage PRIMARY KEY (county_id, amenity),
    CONSTRAINT ck_county_amenity_coverage_amenity CHECK (amenity IN ('POOL', 'SPA', 'GARAGE', 'FIREPLACE', 'DOCK'))
);
