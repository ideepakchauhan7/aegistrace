ALTER TABLE aegistrace.hosted_google_account
    ADD COLUMN auth_version INT NOT NULL DEFAULT 0;

CREATE INDEX hosted_email_verification_expiry_idx
    ON aegistrace.hosted_email_verification (expires_at);

CREATE TABLE aegistrace.hosted_login_attempt (
    email VARCHAR(320) PRIMARY KEY,
    attempts INT NOT NULL DEFAULT 0,
    window_started_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX hosted_login_attempt_window_idx
    ON aegistrace.hosted_login_attempt (window_started_at);

CREATE TABLE aegistrace.hosted_password_reset (
    email VARCHAR(320) PRIMARY KEY,
    code_hash VARCHAR(100) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX hosted_password_reset_expiry_idx
    ON aegistrace.hosted_password_reset (expires_at);
