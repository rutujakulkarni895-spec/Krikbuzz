ALTER TABLE balls
    ADD COLUMN non_striker VARCHAR(120) NOT NULL DEFAULT 'J. Patel',
    ADD COLUMN batter_runs INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN extras INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN extra_type VARCHAR(10) NOT NULL DEFAULT 'NONE',
    ADD COLUMN legal_delivery BOOLEAN NOT NULL DEFAULT true,
    ADD COLUMN next_striker VARCHAR(120) NOT NULL DEFAULT 'A. Singh',
    ADD COLUMN next_non_striker VARCHAR(120) NOT NULL DEFAULT 'J. Patel';

UPDATE balls SET next_striker = batter, next_non_striker = non_striker;

ALTER TABLE balls
    ADD CONSTRAINT balls_extra_type_check
        CHECK (extra_type IN ('NONE', 'WIDE', 'NO_BALL', 'BYE')),
    ADD CONSTRAINT balls_runs_nonnegative_check
        CHECK (runs >= 0 AND batter_runs >= 0 AND extras >= 0);
