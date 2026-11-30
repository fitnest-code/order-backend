-- ABB (TamKart) gateway redirect URLs include a long P_SIGN and exceed varchar(255).
-- That aborted BF /api/v3/checkout after payment-backend already created the PENDING payment
-- (DataIntegrityViolationException on orders.provider_reference), so iOS TamKart taksit failed.
ALTER TABLE orders
    ALTER COLUMN provider_reference TYPE TEXT;
