-- SCRUM-245: how many properties the alert's saved search matched when the current check started, so the monitoring
-- response can report progress (scannedMatches of totalMatches). Counted once per check, at most up to the alert
-- match limit (alerts.max-matches); NULL until a check starts, and for a search blocked as too broad.
ALTER TABLE alert_evaluation_states ADD COLUMN IF NOT EXISTS total_matches BIGINT;
