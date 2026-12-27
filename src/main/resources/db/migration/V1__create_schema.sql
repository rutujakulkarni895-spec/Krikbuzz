CREATE TABLE users (
    id BIGSERIAL PRIMARY KEY,
    email VARCHAR(320) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    name VARCHAR(120) NOT NULL,
    role VARCHAR(10) NOT NULL CHECK (role IN ('FAN', 'ADMIN')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE matches (
    id VARCHAR(40) PRIMARY KEY,
    home_team VARCHAR(100) NOT NULL,
    away_team VARCHAR(100) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'LIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE balls (
    id BIGSERIAL PRIMARY KEY,
    match_id VARCHAR(40) NOT NULL REFERENCES matches(id),
    seq BIGINT NOT NULL,
    innings INTEGER NOT NULL,
    over_number INTEGER NOT NULL,
    ball_number INTEGER NOT NULL,
    batter VARCHAR(120) NOT NULL,
    bowler VARCHAR(120) NOT NULL,
    runs INTEGER NOT NULL,
    wicket BOOLEAN NOT NULL DEFAULT false,
    description VARCHAR(240) NOT NULL,
    cycle INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (match_id, seq)
);

CREATE INDEX balls_match_seq_idx ON balls (match_id, seq);

CREATE TABLE predictions (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id),
    match_id VARCHAR(40) NOT NULL REFERENCES matches(id),
    innings INTEGER NOT NULL,
    over_number INTEGER NOT NULL,
    bucket VARCHAR(10) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE chat_messages (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id),
    match_id VARCHAR(40) NOT NULL REFERENCES matches(id),
    text VARCHAR(500) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

INSERT INTO matches (id, home_team, away_team)
VALUES ('demo', 'Harbour Hawks', 'Valley Strikers')
ON CONFLICT (id) DO NOTHING;
