-- Lets the professionals list count a realtor's recent contact requests without reading every request they ever
-- received. For each realtor licensed in the property's state, the ranking (JdbcProfessionalRankingRepository) reads
-- the requests submitted in the last 90 days, then each request's lead. idx_property_contact_professional
-- (professional_user_id, id DESC) finds a realtor's requests but not the time window: measured with 5,000 realtors
-- and two years of requests (1,000,000, 50,000 of them recent), one page read about 1.29 million buffers; with this
-- index about 285,000. lead_id is included so the requests are read from the index alone.
-- V75 and V76 are reserved by open pull requests, V77 is building characteristics and V78 is reserved by an open
-- branch, so this is V79.
-- Apply by hand in ONE transaction (psql -1 -f ...). Adds one index; changes no table or row. Safe to run again.

SET LOCAL lock_timeout = '10s';   -- building the index blocks new contact requests until commit: fail fast

CREATE INDEX IF NOT EXISTS idx_property_contact_professional_submitted
    ON property_contact_requests (professional_user_id, submitted_at) INCLUDE (lead_id);
