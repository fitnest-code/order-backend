-- SCRUM-269 follow-up: the admin payment method is limited to the two special rails,
-- ABB BNPL and Birbank - Böl ödə. V120 backfilled card rails from
-- purchase_payment_provider; clear values that are no longer exposed to admins.

UPDATE subscriptions
SET payment_method = NULL
WHERE payment_method IN ('DEBIT_CARD', 'INSTALLMENT_CARD');
