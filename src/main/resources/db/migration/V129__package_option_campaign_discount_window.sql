-- Campaign (time-bound) discounted price for package options.
-- Existing price_discounted remains the permanent/base discounted price and is not overwritten by campaign windows.
ALTER TABLE membership_plan_options
    ADD COLUMN IF NOT EXISTS campaign_price_discounted NUMERIC(19, 2),
    ADD COLUMN IF NOT EXISTS discount_start_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS discount_end_at TIMESTAMPTZ;
