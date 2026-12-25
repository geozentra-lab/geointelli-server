-- SCRUM-122: the asking-price and status history of each imported listing (SCRUM-119, V66). Parent story SCRUM-51.
-- PostgreSQL only. Requires V66 (listings). See docs/property-listings.md, section "History".
-- V71 is the last migration on master, so this is V72.
-- Apply by hand in ONE transaction (psql -1 -f ...), right before deploying the code that writes this table, with no
-- listing import in between (docs/property-listings.md, "Applying V72"). Adds one table, fills it from the stored
-- listings and adds one index to listings; changes no existing row. Size: one row per stored listing at first (about
-- 100 bytes a row with its index), then one row per observed change.
--
-- Why: the source gives a snapshot of each listing, not its past prices, and a re-import replaces the stored values.
-- From now on every import (ListingImportServiceImpl) adds an observation when a listing is new, or when its asking
-- price or status differs from its latest observation, in the same transaction as the listing itself. An unchanged
-- re-import adds nothing, and a file older than the stored listing is not written, so it adds nothing either.
--
-- Rules: only the asking price (what the seller asks) is kept here, never a completed-sale price; our sale history is
-- the county sales table. A value the source does not give is NULL, never 0.

SET lock_timeout = '10s';   -- the foreign keys and the index lock listings and listing_imports until commit: fail fast

CREATE TABLE listing_observations (
    id BIGSERIAL PRIMARY KEY,
    listing_id BIGINT NOT NULL REFERENCES listings (id) ON DELETE CASCADE,
    -- the import that observed these values
    import_id BIGINT NOT NULL REFERENCES listing_imports (id),
    listing_status VARCHAR(16) NOT NULL,
    -- asking price as stored for the listing after that import, USD; NULL when the source never gave one
    asking_price NUMERIC(14, 2),
    -- last change of the record at the source (source last_update_date), as given by the source; may be NULL
    source_updated_at TIMESTAMP WITH TIME ZONE,
    -- when the observing import's file was collected from the source; always known
    collected_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_listing_observations_status
        CHECK (listing_status IN ('FOR_SALE', 'PENDING', 'SOLD', 'OFF_MARKET', 'OTHER')),
    CONSTRAINT ck_listing_observations_price CHECK (asking_price IS NULL OR asking_price >= 0)
);
-- the latest observation of a listing (import), and a listing's observations in order (history)
CREATE INDEX idx_listing_observations_listing ON listing_observations (listing_id, id);
-- the listings one import wrote: every import reads them to record their changes, without reading the whole table
CREATE INDEX idx_listings_last_import_id ON listings (last_import_id);

-- Starting point: one observation per stored listing, with its current values, so no listing starts without history.
-- A record with an empty source_listing_id is a home that was never listed at the source, not a listing: it has no
-- history.
INSERT INTO listing_observations (listing_id, import_id, listing_status, asking_price, source_updated_at,
                                  collected_at, created_at)
SELECT id, last_import_id, listing_status, asking_price, source_updated_at, collected_at, now()
FROM listings
WHERE source_listing_id <> ''
ORDER BY id;
