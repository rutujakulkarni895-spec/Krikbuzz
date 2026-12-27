CREATE TABLE ball_commentary (
    match_id VARCHAR(40) NOT NULL,
    seq BIGINT NOT NULL,
    text VARCHAR(240) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (match_id, seq),
    FOREIGN KEY (match_id, seq) REFERENCES balls (match_id, seq) ON DELETE CASCADE
);
