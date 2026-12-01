-- SCRUM-207: County crime scores: the first scores, one row per Florida county (67), ranked from FDLE's rates.
-- Source: Florida Department of Law Enforcement (FDLE), "Total Index Crime by County, 1989-2020", sheet 2020
-- (updated 09/2022), collected on 2026-11-30. Crimes reported to the police, not arrests.
-- source_value: FDLE's index rate per 100,000 residents (murder, rape, robbery, aggravated assault, burglary,
-- larceny, motor vehicle theft), rounded to two decimals.
-- score: share of the 67 counties whose rate is lower than or equal to the county's, x 100 (from 1.49 to 100;
-- higher means more reported crime). FDLE publishes no score and no label, so rating_label stays NULL.
-- FDLE's sheet spells Osceola "Osecola"; it is stored under the FIPS code of Osceola (12097).
-- 2020 is the latest complete year found: in the 2021 file 167 of 685 agencies have no figures.
--
-- Apply by hand in ONE transaction (psql -1 -f ...), after V54. Counties are matched by FIPS code (V42).
-- Safe to apply again: an unchanged row is not rewritten. New or corrected figures go in a new migration.
INSERT INTO county_crime_scores (county_id, method_version, score, source_value, source_scale, rating_label,
                                 source_name, source_url, data_year, collected_on)
SELECT c.id, 'fdle-rate-percentile-v1', v.score, v.rate, 'Index crimes per 100,000 residents', NULL,
       'Florida Department of Law Enforcement, Total Index Crime by County',
       'https://www.fdle.state.fl.us/home/showpublisheddocument/288/639262234767000000', 2020, DATE '2026-11-30'
FROM (VALUES
        ('12001', 98.51, 3208.54), -- Alachua
        ('12003', 37.31, 1422.96), -- Baker
        ('12005', 95.52, 3122.53), -- Bay
        ('12007', 25.37, 1291.56), -- Bradford
        ('12009', 76.12, 2134.60), -- Brevard
        ('12011', 83.58, 2434.77), -- Broward
        ('12013', 19.40, 1097.38), -- Calhoun
        ('12015', 16.42, 1034.04), -- Charlotte
        ('12017', 46.27, 1561.76), -- Citrus
        ('12019', 41.79, 1512.92), -- Clay
        ('12021', 22.39, 1208.41), -- Collier
        ('12023', 85.07, 2618.35), -- Columbia
        ('12027', 61.19, 1984.79), -- DeSoto
        ('12029', 47.76, 1572.35), -- Dixie
        ('12031', 100.00, 3508.06), -- Duval
        ('12033', 97.01, 3181.20), -- Escambia
        ('12035', 14.93, 997.07), -- Flagler
        ('12037', 68.66, 2048.21), -- Franklin
        ('12039', 17.91, 1077.32), -- Gadsden
        ('12041', 2.99, 662.32), -- Gilchrist
        ('12043', 11.94, 940.55), -- Glades
        ('12045', 52.24, 1684.32), -- Gulf
        ('12047', 77.61, 2223.75), -- Hamilton
        ('12049', 73.13, 2091.61), -- Hardee
        ('12051', 74.63, 2121.94), -- Hendry
        ('12053', 38.81, 1449.12), -- Hernando
        ('12055', 71.64, 2084.25), -- Highlands
        ('12057', 35.82, 1400.16), -- Hillsborough
        ('12059', 23.88, 1239.94), -- Holmes
        ('12061', 28.36, 1321.51), -- Indian River
        ('12063', 5.97, 802.80), -- Jackson
        ('12065', 82.09, 2403.78), -- Jefferson
        ('12067', 1.49, 540.85), -- Lafayette
        ('12069', 55.22, 1729.01), -- Lake
        ('12071', 32.84, 1361.51), -- Lee
        ('12073', 92.54, 3059.60), -- Leon
        ('12075', 86.57, 2625.96), -- Levy
        ('12077', 4.48, 699.71), -- Liberty
        ('12079', 43.28, 1551.12), -- Madison
        ('12081', 64.18, 2000.40), -- Manatee
        ('12083', 70.15, 2056.04), -- Marion
        ('12085', 29.85, 1321.75), -- Martin
        ('12086', 89.55, 2859.58), -- Miami-Dade
        ('12087', 50.75, 1640.90), -- Monroe
        ('12089', 31.34, 1335.45), -- Nassau
        ('12091', 58.21, 1825.44), -- Okaloosa
        ('12093', 91.04, 2956.40), -- Okeechobee
        ('12095', 88.06, 2804.43), -- Orange
        ('12097', 59.70, 1920.40), -- Osceola
        ('12099', 80.60, 2299.36), -- Palm Beach
        ('12101', 49.25, 1588.54), -- Pasco
        ('12103', 79.10, 2252.21), -- Pinellas
        ('12105', 53.73, 1694.47), -- Polk
        ('12107', 67.16, 2031.93), -- Putnam
        ('12109', 13.43, 979.77), -- St. Johns
        ('12111', 34.33, 1395.44), -- St. Lucie
        ('12113', 10.45, 936.89), -- Santa Rosa
        ('12115', 56.72, 1755.19), -- Sarasota
        ('12117', 44.78, 1551.62), -- Seminole
        ('12119', 8.96, 881.05), -- Sumter
        ('12121', 65.67, 2008.23), -- Suwannee
        ('12123', 94.03, 3070.96), -- Taylor
        ('12125', 7.46, 869.57), -- Union
        ('12127', 62.69, 1986.48), -- Volusia
        ('12129', 40.30, 1480.24), -- Wakulla
        ('12131', 26.87, 1316.85), -- Walton
        ('12133', 20.90, 1148.65)  -- Washington
     ) AS v(fips, score, rate)
JOIN counties c ON c.fips_code = v.fips
ON CONFLICT (county_id, method_version) DO UPDATE
SET score = EXCLUDED.score, source_value = EXCLUDED.source_value, source_scale = EXCLUDED.source_scale,
    rating_label = EXCLUDED.rating_label, source_name = EXCLUDED.source_name, source_url = EXCLUDED.source_url,
    data_year = EXCLUDED.data_year, collected_on = EXCLUDED.collected_on, updated_at = CURRENT_TIMESTAMP
WHERE (county_crime_scores.score, county_crime_scores.source_value, county_crime_scores.source_scale,
       county_crime_scores.rating_label, county_crime_scores.source_name, county_crime_scores.source_url,
       county_crime_scores.data_year, county_crime_scores.collected_on)
   IS DISTINCT FROM
      (EXCLUDED.score, EXCLUDED.source_value, EXCLUDED.source_scale, EXCLUDED.rating_label, EXCLUDED.source_name,
       EXCLUDED.source_url, EXCLUDED.data_year, EXCLUDED.collected_on);

-- Counties of the list that this database does not have get no row (the API answers NO_DATA)
DO $$
DECLARE
    loaded INTEGER;
BEGIN
    SELECT count(*) INTO loaded FROM county_crime_scores WHERE method_version = 'fdle-rate-percentile-v1';
    RAISE NOTICE 'County crime scores: % of 67 Florida counties', loaded;
END $$;
