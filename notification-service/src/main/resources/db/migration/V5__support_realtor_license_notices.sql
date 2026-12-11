-- SCRUM-222: account notices. A REALTOR_LICENSE_VERIFIED notification is about the recipient's own account, not an
-- alert rule, saved search or property.
ALTER TABLE notifications ADD CONSTRAINT ck_notification_license_target CHECK (
    event_type <> 'REALTOR_LICENSE_VERIFIED' OR (alert_rule_id IS NULL AND saved_search_id IS NULL AND property_id IS NULL));

-- Its email is a delivery with cadence ACCOUNT, sent at once to the account email whatever the preferences. It waits
-- as QUEUED until the email worker claims it; QUEUED is new, the other statuses are those of V2.
ALTER TABLE notification_email_deliveries DROP CONSTRAINT notification_email_deliveries_status_check;
ALTER TABLE notification_email_deliveries ADD CONSTRAINT notification_email_deliveries_status_check
    CHECK (status IN ('QUEUED','SENDING','RETRY','ACCEPTED','FAILED','UNKNOWN','SUPPRESSED'));
CREATE INDEX idx_notification_email_account_due ON notification_email_deliveries(next_attempt_at, id)
    WHERE cadence = 'ACCOUNT' AND status IN ('QUEUED','RETRY');
