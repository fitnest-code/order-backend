-- Repeatable, not versioned: it reaches production before V122 and V123, which Flyway would then skip.
-- One row per day, plan and status. Past ACTIVE counts cannot be rebuilt from subscriptions
-- (used-up, replaced and cancelled rows keep their original end_at), so they are recorded daily.
CREATE TABLE IF NOT EXISTS subscription_daily_counts (
    day        DATE        NOT NULL,
    plan_id    BIGINT      NOT NULL,
    status     VARCHAR(16) NOT NULL,
    sub_count  BIGINT      NOT NULL,
    PRIMARY KEY (day, plan_id, status)
);

-- Dashboard period queries and the "had an earlier subscription" check.
CREATE INDEX IF NOT EXISTS idx_subscription_start_at ON subscriptions (start_at);
