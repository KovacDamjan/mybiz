-- Only the fact that the one-time setup reset ran is retained. No business data or token is stored.
CREATE TABLE synthetic_reset_receipt (
    one_time boolean PRIMARY KEY CHECK (one_time),
    completed_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
