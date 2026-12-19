-- Admin user id behind an ADMIN home-gym selection (shown in the admin history). Nullable: older rows and customer selections have none.
ALTER TABLE subscription_home_gym ADD COLUMN IF NOT EXISTS selected_by BIGINT;
