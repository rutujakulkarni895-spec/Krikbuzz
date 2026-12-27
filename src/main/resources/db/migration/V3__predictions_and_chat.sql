ALTER TABLE predictions
    ADD COLUMN cycle INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN points INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN resolved_at TIMESTAMPTZ;

ALTER TABLE predictions
    ADD CONSTRAINT predictions_bucket_check CHECK (bucket IN ('0-5', '6-10', '11+')),
    ADD CONSTRAINT predictions_points_check CHECK (points IN (0, 3, 10));

CREATE UNIQUE INDEX predictions_one_per_user_over_idx
    ON predictions (match_id, user_id, cycle, innings, over_number);

CREATE INDEX predictions_leaderboard_idx ON predictions (match_id, points DESC);
