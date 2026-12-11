-- SCRUM-134 market price and rent statistics: local verification rows for the Postman collection.
-- LOCAL TEST DATABASES ONLY: never load into a shared environment.
-- Needs V48 (market evidence) and V60 (rent evidence). Deletes and re-inserts its own rows (sources TEST_134_%).
-- The SAMPLE_PROVIDER market rows and the SAMPLE_LISTINGS rent row of ZIP 33139 come from the SCRUM-131 and
-- SCRUM-132 sample files (samples/market-evidence, samples/rent-evidence), imported through their endpoints.

-- 1. Market evidence (sales and listings)
BEGIN;
DELETE FROM market_evidence_observations WHERE source LIKE 'TEST_134_%';

-- ZIP 33139: 12 months (Nov 2025 - Oct 2026) of sales and listings from TEST_134_PROVIDER_A
INSERT INTO market_evidence_observations (evidence_type, source, source_dataset, source_release_date,
    geography_level, geography_code, geography_name, period_start, period_end, observation_kind, currency,
    sale_count, median_sale_price, average_sale_price, median_sale_price_per_sqft,
    imported_at, created_at, updated_at)
SELECT 'SALE', 'TEST_134_PROVIDER_A', 'scrum134_test.csv', DATE '2026-11-10', 'ZIP', '33139', 'Miami Beach',
       m, (m + INTERVAL '1 month - 1 day')::date, 'ACTUAL', 'USD',
       30 + i, 590000 + i * 3000, 640000 + i * 3000, 690 + i * 2,
       now(), now(), now()
FROM generate_series(0, 11) AS i, LATERAL (SELECT (DATE '2025-11-01' + make_interval(months => i))::date AS m) d;

INSERT INTO market_evidence_observations (evidence_type, source, source_dataset, source_release_date,
    geography_level, geography_code, geography_name, period_start, period_end, observation_kind, currency,
    active_listing_count, new_listing_count, median_asking_price, average_asking_price,
    median_asking_price_per_sqft, median_days_on_market, price_reduced_count,
    imported_at, created_at, updated_at)
SELECT 'ASKING', 'TEST_134_PROVIDER_A', 'scrum134_test.csv', DATE '2026-11-10', 'ZIP', '33139', 'Miami Beach',
       m, (m + INTERVAL '1 month - 1 day')::date, 'ACTUAL', 'USD',
       300 - i * 4, 90 + i, 705000 - i * 1500, 760000 - i * 1500, 780 - i, 50 + i, 40 + i,
       now(), now(), now()
FROM generate_series(0, 11) AS i, LATERAL (SELECT (DATE '2025-11-01' + make_interval(months => i))::date AS m) d;

-- ZIP 33139: one quarterly ESTIMATE from the same provider, must be left out and counted
INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code, period_start,
    period_end, observation_kind, sale_count, median_sale_price, imported_at, created_at, updated_at)
VALUES ('SALE', 'TEST_134_PROVIDER_A', 'ZIP', '33139', DATE '2026-07-01', DATE '2026-09-30', 'ESTIMATE',
        120, 999999, now(), now(), now());

-- ZIP 33140: sales for 2 months only; listings for 3 months with only 6 active listings
INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code, geography_name,
    period_start, period_end, sale_count, median_sale_price, imported_at, created_at, updated_at)
VALUES ('SALE', 'TEST_134_PROVIDER_A', 'ZIP', '33140', 'Miami Beach', DATE '2026-09-01', DATE '2026-09-30', 25, 880000, now(), now(), now()),
       ('SALE', 'TEST_134_PROVIDER_A', 'ZIP', '33140', 'Miami Beach', DATE '2026-10-01', DATE '2026-10-31', 28, 905000, now(), now(), now());
INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code, geography_name,
    period_start, period_end, active_listing_count, median_asking_price, imported_at, created_at, updated_at)
VALUES ('ASKING', 'TEST_134_PROVIDER_A', 'ZIP', '33140', 'Miami Beach', DATE '2026-08-01', DATE '2026-08-31', 8, 990000, now(), now(), now()),
       ('ASKING', 'TEST_134_PROVIDER_A', 'ZIP', '33140', 'Miami Beach', DATE '2026-09-01', DATE '2026-09-30', 7, 985000, now(), now(), now()),
       ('ASKING', 'TEST_134_PROVIDER_A', 'ZIP', '33140', 'Miami Beach', DATE '2026-10-01', DATE '2026-10-31', 6, 979000, now(), now(), now());
COMMIT;
SELECT source, geography_code, evidence_type, observation_kind, count(*) FROM market_evidence_observations
GROUP BY 1, 2, 3, 4 ORDER BY 2, 1, 3, 4;

-- 2. Rent evidence
BEGIN;
DELETE FROM rent_evidence_observations WHERE source LIKE 'TEST_134_RENT_%';
INSERT INTO rent_evidence_observations (source, evidence_type, geography_level, geography_code, geography_name,
    period_start, period_end, observation_kind, currency, rent_period, bedrooms, median_rent, average_rent,
    median_rent_per_sqft, median_rent_moe, sample_count, source_dataset, source_release_date,
    imported_at, created_at, updated_at) VALUES
-- ZIP 33141: asking rents of provider A (ACTUAL, monthly, this year and one year earlier) + a newer ESTIMATE of B
('TEST_134_RENT_A','ASKING','ZIP','33141','North Beach','2026-10-01','2026-10-31','ACTUAL','USD','MONTHLY',NULL,2800,3000,2.90,NULL,95,'test listings 2026-10','2026-11-05',now(),now(),now()),
('TEST_134_RENT_A','ASKING','ZIP','33141','North Beach','2025-10-01','2025-10-31','ACTUAL','USD','MONTHLY',NULL,2600,2750,2.70,NULL,88,'test listings 2025-10','2025-11-05',now(),now(),now()),
('TEST_134_RENT_A','ASKING','ZIP','33141','North Beach','2026-10-01','2026-10-31','ACTUAL','USD','MONTHLY',2,3100,NULL,NULL,NULL,40,'test listings 2026-10','2026-11-05',now(),now(),now()),
('TEST_134_RENT_B','ASKING','ZIP','33141','North Beach','2026-11-01','2026-11-30','ESTIMATE','USD','MONTHLY',NULL,2900,NULL,NULL,NULL,NULL,'test model 2026-11','2026-12-01',now(),now(),now()),
-- ZIP 33141: achieved rent, Census-like 5-year ESTIMATE with a margin of error and no sample
('TEST_134_RENT_C','ACHIEVED','ZIP','33141','North Beach','2019-01-01','2023-12-31','ESTIMATE','USD','MONTHLY',NULL,2094,NULL,NULL,236,NULL,'test survey 2019-2023 5-year','2024-12-12',now(),now(),now()),
-- ZIP 33142: achieved rent published per YEAR (converted to monthly) with the year before
('TEST_134_RENT_A','ACHIEVED','ZIP','33142','Allapattah','2025-01-01','2025-12-31','ACTUAL','USD','ANNUAL',NULL,30000,NULL,NULL,2400,150,'test leases 2025','2026-02-01',now(),now(),now()),
('TEST_134_RENT_A','ACHIEVED','ZIP','33142','Allapattah','2024-01-01','2024-12-31','ACTUAL','USD','ANNUAL',NULL,28800,NULL,NULL,2400,140,'test leases 2024','2025-02-01',now(),now(),now()),
-- ZIP 33143: asking rent with a sample under 10
('TEST_134_RENT_A','ASKING','ZIP','33143','South Miami','2026-10-01','2026-10-31','ACTUAL','USD','MONTHLY',NULL,3300,NULL,NULL,NULL,6,'test listings 2026-10','2026-11-05',now(),now(),now()),
-- ZIP 33144: asking rents per bedroom only (no all-sizes figure)
('TEST_134_RENT_A','ASKING','ZIP','33144','West Miami','2026-10-01','2026-10-31','ACTUAL','USD','MONTHLY',1,1900,NULL,NULL,NULL,30,'test listings 2026-10','2026-11-05',now(),now(),now()),
('TEST_134_RENT_A','ASKING','ZIP','33144','West Miami','2026-10-01','2026-10-31','ACTUAL','USD','MONTHLY',2,2400,NULL,NULL,NULL,25,'test listings 2026-10','2026-11-05',now(),now(),now());
COMMIT;
