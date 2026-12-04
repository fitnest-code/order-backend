-- Admin-facing payment method shown on the customer list/profile.
-- Manual rails (Birbank - Böl ödə / ABB BNPL) are stored at subscription-assign time;
-- card rails (debit vs installment) are derived from the latest SUCCESS payment when unset.

ALTER TABLE subscriptions
    ADD COLUMN IF NOT EXISTS payment_method VARCHAR(32);

-- Historical rows that carried the manual rail in purchase_payment_provider.
UPDATE subscriptions
SET payment_method = CASE
    WHEN purchase_payment_provider IN ('KAPITAL_BOL_ODE', 'BIRBANK_BOL_ODE') THEN 'BIRBANK_BOL_ODE'
    WHEN purchase_payment_provider IN ('ABB_BNPL', 'DEBIT_CARD', 'INSTALLMENT_CARD') THEN purchase_payment_provider
    ELSE NULL
END
WHERE payment_method IS NULL
  AND purchase_payment_provider IN ('ABB_BNPL', 'KAPITAL_BOL_ODE', 'BIRBANK_BOL_ODE', 'DEBIT_CARD', 'INSTALLMENT_CARD');
