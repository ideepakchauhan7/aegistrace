ALTER TABLE aegistrace.hosted_google_account ALTER COLUMN google_subject DROP NOT NULL;
ALTER TABLE aegistrace.hosted_google_account ADD COLUMN password_hash VARCHAR(100);
ALTER TABLE aegistrace.hosted_google_account ADD COLUMN email_verified BOOLEAN NOT NULL DEFAULT FALSE;

CREATE UNIQUE INDEX hosted_google_account_email_ci_uq ON aegistrace.hosted_google_account (lower(email));

CREATE TABLE aegistrace.hosted_email_verification (
    email VARCHAR(320) PRIMARY KEY,
    code_hash VARCHAR(100) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempts INT NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 5),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

UPDATE aegistrace.hosted_google_account SET email_verified=TRUE WHERE google_subject IS NOT NULL;
