-- SCRUM-243: sale price, commission and side of a CRM deal, entered by the realtor.
-- All columns are optional, so existing deals keep NULL and nothing is backfilled.
-- The commission is either a percent of the sale price or a fixed amount, never both.
-- One statement per change so the same file also runs on H2 in the CRM tests.

ALTER TABLE crm_transactions ADD COLUMN sale_price NUMERIC(14,2);
ALTER TABLE crm_transactions ADD COLUMN commission_percent NUMERIC(5,2);
ALTER TABLE crm_transactions ADD COLUMN commission_amount NUMERIC(14,2);
ALTER TABLE crm_transactions ADD COLUMN side VARCHAR(10);

ALTER TABLE crm_transactions ADD CONSTRAINT ck_crm_transaction_sale_price
    CHECK (sale_price IS NULL OR (sale_price > 0 AND sale_price <= 1000000000));
ALTER TABLE crm_transactions ADD CONSTRAINT ck_crm_transaction_commission_percent
    CHECK (commission_percent IS NULL OR (commission_percent >= 0 AND commission_percent <= 100));
ALTER TABLE crm_transactions ADD CONSTRAINT ck_crm_transaction_commission_amount
    CHECK (commission_amount IS NULL OR (commission_amount >= 0 AND commission_amount <= 1000000000));
ALTER TABLE crm_transactions ADD CONSTRAINT ck_crm_transaction_one_commission
    CHECK (commission_percent IS NULL OR commission_amount IS NULL);
ALTER TABLE crm_transactions ADD CONSTRAINT ck_crm_transaction_side
    CHECK (side IS NULL OR side IN ('BUYER','SELLER','BOTH'));
