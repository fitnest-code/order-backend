-- SCRUM-237: subcategory visits never become home-gym visits, so the visit must remember it.
ALTER TABLE gym_visits ADD COLUMN IF NOT EXISTS subcategory BOOLEAN NOT NULL DEFAULT FALSE;
