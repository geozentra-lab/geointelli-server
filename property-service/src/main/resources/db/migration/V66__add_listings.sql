-- SCRUM-119: listings imported from an authorized listing source (SCRUM-118, V45). Parent story SCRUM-50.
-- PostgreSQL only. Requires V10 (counties) and V45 (listing_sources). See docs/listing-import.md.
-- V63 and V64 are on master and V65 (tax bills, payments and valuations) is applied by hand, so this is V66.
-- Apply by hand in ONE transaction (psql -1 -f ...). Adds two tables; changes no existing table or row.
--
-- Rules: the asking price and the completed-sale price are separate columns, never mixed. A value the source does
-- not give is NULL, never 0. A listing is identified by its source identifiers, never by a file row number.
-- Matching a listing to one of our properties is SCRUM-120; nothing here links to properties yet.

-- 1. Imports: one row per successful import of one file. records_read = created + updated + unchanged + older
-- + rejected.
CREATE TABLE listing_imports (
    id BIGSERIAL PRIMARY KEY,
    source_code VARCHAR(64) NOT NULL REFERENCES listing_sources (code),
    file_name VARCHAR(200),
    -- when the collector fetched the file from the source
    collected_at TIMESTAMP WITH TIME ZONE NOT NULL,
    records_read INTEGER NOT NULL,
    created INTEGER NOT NULL,
    updated INTEGER NOT NULL,
    unchanged INTEGER NOT NULL,
    -- records not written because the stored row was updated more recently at the source
    older INTEGER NOT NULL,
    rejected INTEGER NOT NULL,
    -- rejected records by reason, for example {"MISSING_PROPERTY_ID": 3}
    rejection_counts JSONB NOT NULL,
    imported_by VARCHAR(100),
    imported_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_listing_imports_counts
        CHECK (records_read = created + updated + unchanged + older + rejected)
);
CREATE INDEX idx_listing_imports_source ON listing_imports (source_code, imported_at DESC);

-- 2. Listings: ONE row per listing event of a home at the source. A re-import of the same listing updates the row;
-- a relisting of the same home (new listing id) is a new row with the same source_property_id.
CREATE TABLE listings (
    id BIGSERIAL PRIMARY KEY,
    source_code VARCHAR(64) NOT NULL REFERENCES listing_sources (code),
    -- identifiers given by the source (see docs/listing-source-field-mapping.md)
    source_property_id VARCHAR(40) NOT NULL,
    -- empty string when the home was never listed at the source (provider listing_id null)
    source_listing_id VARCHAR(40) NOT NULL,
    mls_number VARCHAR(40),
    mls_set VARCHAR(40),
    source_permalink TEXT,
    source_public_record_id VARCHAR(60),
    source_tax_parcel_id VARCHAR(60),
    -- status
    listing_status VARCHAR(16) NOT NULL,
    mls_status VARCHAR(40),
    flag_pending BOOLEAN,
    flag_contingent BOOLEAN,
    flag_new_construction BOOLEAN,
    tags TEXT[],
    -- asking price, USD (what the seller asks)
    asking_price NUMERIC(14, 2),
    asking_price_min NUMERIC(14, 2),
    asking_price_max NUMERIC(14, 2),
    asking_price_per_sqft NUMERIC(10, 2),
    hoa_fee_monthly NUMERIC(10, 2),
    -- last completed sale as the source knows it, USD; never copied to or from the asking price
    last_sold_price NUMERIC(14, 2),
    last_sold_at DATE,
    -- timestamps given by the source
    listed_at TIMESTAMP WITH TIME ZONE,
    pending_at TIMESTAMP WITH TIME ZONE,
    status_changed_at TIMESTAMP WITH TIME ZONE,
    source_updated_at TIMESTAMP WITH TIME ZONE,
    tax_record_updated_at DATE,
    -- newest collected_at of an import whose file held the values stored now (the one that wrote them, or a later
    -- one where they were unchanged). When last_update_date cannot tell which record is newer (equal, or missing on
    -- either side), a record from a file collected before this is older and is not written
    collected_at TIMESTAMP WITH TIME ZONE NOT NULL,
    -- latest collected_at of an import whose file held this listing, whether it was written or not; never moves back
    last_seen_at TIMESTAMP WITH TIME ZONE NOT NULL,
    -- address and location, for the matching of SCRUM-120
    address_line TEXT,
    street_number VARCHAR(20),
    street_direction VARCHAR(10),
    street_name TEXT,
    street_suffix VARCHAR(20),
    unit VARCHAR(40),
    city VARCHAR(100),
    state_code CHAR(2),
    zip_code CHAR(5),
    latitude NUMERIC(9, 6),
    longitude NUMERIC(9, 6),
    county_name VARCHAR(100),
    county_fips CHAR(5) NOT NULL,
    neighborhood_name VARCHAR(100),
    -- home description as listed; the appraiser record in properties stays authoritative
    property_type VARCHAR(40),
    bedrooms INTEGER,
    bathrooms_full INTEGER,
    bathrooms_half INTEGER,
    living_sqft INTEGER,
    lot_sqft INTEGER,
    year_built INTEGER,
    stories INTEGER,
    garage_spaces INTEGER,
    -- provenance: the import that created the row and the last one that changed it
    first_import_id BIGINT NOT NULL REFERENCES listing_imports (id),
    last_import_id BIGINT NOT NULL REFERENCES listing_imports (id),
    -- SHA-256 of the normalized record; the same hash on a re-import means nothing changed
    content_hash CHAR(64) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_listings_source_identity UNIQUE (source_code, source_property_id, source_listing_id),
    CONSTRAINT ck_listings_seen CHECK (last_seen_at >= collected_at),
    CONSTRAINT ck_listings_status
        CHECK (listing_status IN ('FOR_SALE', 'PENDING', 'SOLD', 'OFF_MARKET', 'OTHER')),
    CONSTRAINT ck_listings_prices CHECK (
        (asking_price IS NULL OR asking_price >= 0)
        AND (asking_price_min IS NULL OR asking_price_min >= 0)
        AND (asking_price_max IS NULL OR asking_price_max >= 0)
        AND (asking_price_per_sqft IS NULL OR asking_price_per_sqft >= 0)
        AND (hoa_fee_monthly IS NULL OR hoa_fee_monthly >= 0)
        AND (last_sold_price IS NULL OR last_sold_price >= 0)),
    CONSTRAINT ck_listings_zip_code CHECK (zip_code IS NULL OR zip_code ~ '^[0-9]{5}$'),
    CONSTRAINT ck_listings_county_fips CHECK (county_fips ~ '^[0-9]{5}$')
);
CREATE INDEX idx_listings_zip_code ON listings (zip_code);
CREATE INDEX idx_listings_county_fips ON listings (county_fips);
