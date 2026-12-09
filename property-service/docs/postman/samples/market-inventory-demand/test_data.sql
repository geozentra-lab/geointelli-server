-- SCRUM-135 local test data ONLY (Docker scrum200-pg). Remove with the DELETEs at the top.
BEGIN;
DELETE FROM market_evidence_observations WHERE source LIKE 'TEST_135%';
DELETE FROM economic_indicator_observations WHERE source_vintage = 'TEST_135';

-- County 12099 (Palm Beach): provider A, 24 months SALE + ASKING, everything reported
INSERT INTO market_evidence_observations (evidence_type, source, source_dataset, source_release_date, geography_level,
  geography_code, geography_name, period_start, period_end, observation_kind, sale_count, median_sale_price,
  active_listing_count, new_listing_count, median_asking_price, median_days_on_market, price_reduced_count,
  imported_at, created_at, updated_at)
SELECT t, 'TEST_135_A', 'test_monthly', (m + interval '1 month 14 days')::date, 'COUNTY', '12099', 'Palm Beach',
  m::date, (m + interval '1 month - 1 day')::date, 'ACTUAL',
  CASE WHEN t='SALE' THEN 1000 + 20*i END, CASE WHEN t='SALE' THEN 500000 END,
  CASE WHEN t='ASKING' THEN 5000 - 10*i END, CASE WHEN t='ASKING' THEN 1200 + i END,
  CASE WHEN t='ASKING' THEN 560000 END, CASE WHEN t='ASKING' THEN 40 + i END, CASE WHEN t='ASKING' THEN 700 END,
  now(), now(), now()
FROM generate_series(0, 23) i, LATERAL (SELECT date '2024-11-01' + make_interval(months => i) AS m) d,
     unnest(ARRAY['SALE','ASKING']) t;
-- provider B: 3 months only (listed in otherSources), and one ESTIMATE row of provider A (left out)
INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code, period_start,
  period_end, observation_kind, sale_count, imported_at, created_at, updated_at)
VALUES ('SALE','TEST_135_B','COUNTY','12099','2026-08-01','2026-08-31','ACTUAL',900,now(),now(),now()),
       ('SALE','TEST_135_B','COUNTY','12099','2026-09-01','2026-09-30','ACTUAL',910,now(),now(),now()),
       ('SALE','TEST_135_B','COUNTY','12099','2026-10-01','2026-10-31','ACTUAL',920,now(),now(),now()),
       ('SALE','TEST_135_A','COUNTY','12099','2026-07-01','2026-09-30','ESTIMATE',3000,now(),now(),now());

-- ZIP 33401: 2 months, small market -> INSUFFICIENT_DATA
INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code, geography_name,
  period_start, period_end, observation_kind, sale_count, active_listing_count, new_listing_count,
  price_reduced_count, imported_at, created_at, updated_at)
VALUES ('SALE','TEST_135_A','ZIP','33401','West Palm Beach 33401','2026-09-01','2026-09-30','ACTUAL',3,NULL,NULL,NULL,now(),now(),now()),
       ('SALE','TEST_135_A','ZIP','33401','West Palm Beach 33401','2026-10-01','2026-10-31','ACTUAL',4,NULL,NULL,NULL,now(),now(),now()),
       ('ASKING','TEST_135_A','ZIP','33401','West Palm Beach 33401','2026-09-01','2026-09-30','ACTUAL',NULL,7,2,1,now(),now(),now()),
       ('ASKING','TEST_135_A','ZIP','33401','West Palm Beach 33401','2026-10-01','2026-10-31','ACTUAL',NULL,6,1,2,now(),now(),now());

-- ZIP 33480: listings only (no sales) -> demand NO_DATA, never inferred from listings
INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code, geography_name,
  period_start, period_end, observation_kind, active_listing_count, new_listing_count, median_days_on_market,
  imported_at, created_at, updated_at)
SELECT 'ASKING','TEST_135_A','ZIP','33480','Palm Beach 33480', m::date, (m + interval '1 month - 1 day')::date,
  'ACTUAL', 300, 40, 90, now(), now(), now()
FROM generate_series(date '2026-05-01', date '2026-10-01', interval '1 month') m;

-- ZIP 33405: sales only (no listings) -> inventory NO_DATA, never zero
INSERT INTO market_evidence_observations (evidence_type, source, geography_level, geography_code, geography_name,
  period_start, period_end, observation_kind, sale_count, imported_at, created_at, updated_at)
SELECT 'SALE','TEST_135_A','ZIP','33405','West Palm Beach 33405', m::date, (m + interval '1 month - 1 day')::date,
  'ACTUAL', 25, now(), now(), now()
FROM generate_series(date '2026-05-01', date '2026-10-01', interval '1 month') m;

-- Economic indicators (test values, labelled TEST_135): county 12099 complete, county 12011 one year only
INSERT INTO economic_indicator_observations (indicator_code, geography_level, geography_code, geography_name,
  period_start, period_end, value, observation_kind, source_vintage, source_url, ingested_at, last_verified_at)
VALUES ('POPULATION','COUNTY','12099','Palm Beach County','2024-07-01','2024-07-01',1500000,'ESTIMATE','TEST_135','test://scrum-135',now(),now()),
       ('POPULATION','COUNTY','12099','Palm Beach County','2025-07-01','2025-07-01',1530000,'ESTIMATE','TEST_135','test://scrum-135',now(),now()),
       ('NET_MIGRATION','COUNTY','12099','Palm Beach County','2024-07-01','2025-06-30',24000,'ESTIMATE','TEST_135','test://scrum-135',now(),now()),
       ('EMPLOYMENT','COUNTY','12099','Palm Beach County','2025-10-01','2025-10-31',760000,'ESTIMATE','TEST_135','test://scrum-135',now(),now()),
       ('EMPLOYMENT','COUNTY','12099','Palm Beach County','2026-10-01','2026-10-31',775200,'ESTIMATE','TEST_135','test://scrum-135',now(),now()),
       ('POPULATION','COUNTY','12011','Broward County','2025-07-01','2025-07-01',1970000,'ESTIMATE','TEST_135','test://scrum-135',now(),now());
COMMIT;
SELECT source, geography_code, evidence_type, observation_kind, count(*) FROM market_evidence_observations
WHERE source LIKE 'TEST_135%' GROUP BY 1,2,3,4 ORDER BY 2,1,3,4;
