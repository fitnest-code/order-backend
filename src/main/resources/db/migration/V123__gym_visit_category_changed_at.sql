-- SCRUM-285: one zone correction right after the entry.
ALTER TABLE gym_visits ADD COLUMN IF NOT EXISTS category_changed_at TIMESTAMP;
