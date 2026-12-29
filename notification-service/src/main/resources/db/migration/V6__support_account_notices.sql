-- Account notices: a realtor license submitted for review (to each admin), a license rejected and a role revoked (to
-- the user), and a role request waiting for an admin (to each admin). Like REALTOR_LICENSE_VERIFIED (V5), they are
-- about an account, not an alert rule, saved search or property. A rejected license or a revoked role is also emailed
-- with the ACCOUNT cadence of V5.
ALTER TABLE notifications ADD CONSTRAINT ck_notification_account_notice_target CHECK (
    event_type NOT IN ('REALTOR_LICENSE_SUBMITTED','REALTOR_LICENSE_REJECTED','ROLE_REVOKED','ROLE_REQUEST_PENDING')
    OR (alert_rule_id IS NULL AND saved_search_id IS NULL AND property_id IS NULL));
