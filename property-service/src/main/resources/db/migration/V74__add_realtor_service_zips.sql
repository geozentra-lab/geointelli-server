-- SCRUM-251: the ZIP codes a realtor chooses to work in (their service area). One row per realtor and ZIP, chosen
-- by the realtor through PUT /api/realtors/me/service-zips; no admin review. Kept apart from the license
-- (realtor_license_verifications): a row stays when the license expires or the realtor role is revoked, and only
-- counts while the realtor is active and licensed in the ZIP's state (see docs/realtor-service-zips.md).
-- V71 is the search sort indexes, V72 and V73 are taken by open branches (listing observations, deal prices).
--
-- A ZIP is a Census ZIP Code Tabulation Area of zcta_boundaries (V62). A ZIP used only for PO boxes has no area
-- there, so it cannot be chosen. When a reload of zcta_boundaries removes an area that the Census no longer
-- publishes, the realtors' rows for it are removed with it (ON DELETE CASCADE).
--
-- Apply by hand in ONE transaction (psql -1 -f ...). Adds one table and one index; changes no existing table or row.

CREATE TABLE realtor_service_zips (
    user_id BIGINT NOT NULL REFERENCES users(id),
    zcta CHAR(5) NOT NULL REFERENCES zcta_boundaries(zcta) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_realtor_service_zips PRIMARY KEY (user_id, zcta)
);

-- "Which realtors work in this ZIP?": the primary key starts with user_id, so it cannot answer that.
CREATE INDEX idx_realtor_service_zips_zcta ON realtor_service_zips (zcta);
