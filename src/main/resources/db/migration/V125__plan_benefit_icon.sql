-- Admin-chosen icon per plan service; null keeps the apps' own icon choice.
ALTER TABLE subscription_package_benefits ADD COLUMN IF NOT EXISTS icon VARCHAR(40);
