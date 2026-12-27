CREATE TABLE commentary_cache (
    fact_hash CHAR(64) PRIMARY KEY,
    text VARCHAR(240) NOT NULL
);

DROP TABLE ball_commentary;
