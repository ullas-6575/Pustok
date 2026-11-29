-- Sign-in and sign-up throttling counters, shared by every application instance and kept across restarts.
-- key_hash is an HMAC of the limit name, address and email, so no address or email is stored here.
CREATE TABLE identity_rate_limits (
    key_hash CHAR(64) PRIMARY KEY,
    attempts INTEGER NOT NULL CHECK (attempts > 0),
    window_started_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_identity_rate_limits_window ON identity_rate_limits(window_started_at);
