-- Parcel numbers unique per town where there are towns (Connecticut assesses property by town, not by region).
-- The constraint uq_properties_county_folio UNIQUE (county_id, folio) becomes the unique index
-- uq_properties_county_folio ON (county_id, folio, subdivision_id) NULLS NOT DISTINCT WHERE folio IS NOT NULL:
-- - where subdivision_id is empty (Florida, Arizona, every existing row) the rule is the same as before;
-- - properties without a folio (415,688 on RDS on 2026-12-14) stay allowed, as before: NULLS NOT DISTINCT applies to
--   subdivision_id only because rows without a folio are left out of the index;
-- - folio stays the second column, so the lookups by county and folio (GET by folio for properties and parcels) still
--   use the whole index (a query on folio = ... matches the WHERE folio IS NOT NULL of the index);
-- - the name stays: a duplicate still fails with 'violates unique constraint "uq_properties_county_folio"', which is
--   how the CSV import recognises a duplicate folio (CsvIngestionJobWorker). It is a unique index, no longer a table
--   constraint, because a partial index cannot back one.
-- PostgreSQL 15 or later (NULLS NOT DISTINCT). Apply by hand after V68, OUTSIDE a transaction (no -1: CREATE INDEX
-- CONCURRENTLY cannot run inside one), outside working hours:
--     psql -v ON_ERROR_STOP=1 -f V69__scope_property_folio_by_subdivision.sql
-- Imports and the application keep writing while it runs. On RDS the index takes several minutes and about as much
-- disk as the current one (632 MB). Safe to run again after a failure: it first drops what a failed run left behind.
--
-- Never edit this file once it is applied: changes go in a new migration.

-- Checks the foreign key added NOT VALID by V68, without blocking writes (every value is still empty).
ALTER TABLE properties VALIDATE CONSTRAINT fk_properties_subdivision;

-- A failed concurrent build leaves an INVALID index behind; remove it before building again.
DROP INDEX CONCURRENTLY IF EXISTS uq_properties_place_folio;

CREATE UNIQUE INDEX CONCURRENTLY uq_properties_place_folio
    ON properties (county_id, folio, subdivision_id) NULLS NOT DISTINCT
    WHERE folio IS NOT NULL;

-- Swap in one transaction, so there is no moment without the rule. The DROP INDEX only finds something when a
-- previous run of this file already completed (its index then has the final name).
SET lock_timeout = '10s';
BEGIN;
ALTER TABLE properties DROP CONSTRAINT IF EXISTS uq_properties_county_folio;
DROP INDEX IF EXISTS uq_properties_county_folio;
ALTER INDEX uq_properties_place_folio RENAME TO uq_properties_county_folio;
COMMIT;
