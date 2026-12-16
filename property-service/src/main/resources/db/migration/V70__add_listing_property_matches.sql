-- SCRUM-120: the link between an imported listing (SCRUM-119, V66) and one of our properties. Parent story SCRUM-50.
-- PostgreSQL only. Requires V66 (listings), V68 (county_subdivisions) and V69 (properties.subdivision_id). V68 and
-- V69 come from SCRUM-224 (PR #352), which must be merged first.
-- See docs/listing-property-matching.md.
-- Apply by hand in ONE transaction (psql -1 -f ...). Adds one table; changes no existing table or row.
--
-- ONE row per listing: the latest matching outcome. A listing is attached to a property only when the evidence points
-- to exactly one property (status MATCHED). Unmatched, ambiguous and unresolved listings keep a row with a reason, for
-- review. A link is never replaced silently: when a later run disagrees with it, the link is kept and the row becomes
-- CONFLICT, with the new evidence in candidate_property_ids and evidence.

SET lock_timeout = '10s';   -- the foreign key locks properties until commit: fail fast, never queue its writes

CREATE TABLE listing_property_matches (
    listing_id BIGINT PRIMARY KEY REFERENCES listings (id) ON DELETE CASCADE,
    -- MATCHED: linked; CONFLICT: linked, but the latest run points elsewhere (review);
    -- AMBIGUOUS: several properties or conflicting evidence; UNMATCHED: no property found;
    -- UNRESOLVED: county, town or reference data missing, so no decision was possible
    status VARCHAR(16) NOT NULL,
    -- why the listing is not (or no longer clearly) linked; NULL when MATCHED
    reason VARCHAR(40),
    -- the linked property; set only for MATCHED and CONFLICT
    property_id BIGINT REFERENCES properties (id),
    -- the assessing town of the linked property, when the property is town-scoped (Connecticut); NULL in Florida and
    -- Arizona
    subdivision_id BIGINT REFERENCES county_subdivisions (id),
    -- the evidence that produced the link: ADDRESS_AND_PARCEL or ADDRESS
    method VARCHAR(24),
    -- the properties the evidence pointed to, for review (several for AMBIGUOUS, the new ones for CONFLICT)
    candidate_property_ids BIGINT[] NOT NULL DEFAULT '{}',
    -- details of the decision: address and parcel candidates, towns seen, and for CONFLICT the new outcome
    evidence JSONB NOT NULL DEFAULT '{}',
    -- when the property link was first made; kept while the link stays
    matched_at TIMESTAMP WITH TIME ZONE,
    -- when the listing was last checked, and the listings.updated_at it had then (a newer one means: check again)
    checked_at TIMESTAMP WITH TIME ZONE NOT NULL,
    listing_updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_listing_property_matches_status
        CHECK (status IN ('MATCHED', 'CONFLICT', 'AMBIGUOUS', 'UNMATCHED', 'UNRESOLVED')),
    CONSTRAINT ck_listing_property_matches_link
        CHECK ((status IN ('MATCHED', 'CONFLICT')) = (property_id IS NOT NULL AND matched_at IS NOT NULL)),
    CONSTRAINT ck_listing_property_matches_reason
        CHECK ((status = 'MATCHED') = (reason IS NULL)),
    CONSTRAINT ck_listing_property_matches_method
        CHECK (method IS NULL OR method IN ('ADDRESS_AND_PARCEL', 'ADDRESS'))
);
CREATE INDEX idx_listing_property_matches_status ON listing_property_matches (status, reason);
CREATE INDEX idx_listing_property_matches_property ON listing_property_matches (property_id)
    WHERE property_id IS NOT NULL;
