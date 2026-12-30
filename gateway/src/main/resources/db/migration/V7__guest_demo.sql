CREATE TABLE aegistrace.guest_session (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL UNIQUE REFERENCES aegistrace.tenant(id),
    ip_hash CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    request_count INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX guest_session_ip_created ON aegistrace.guest_session (ip_hash, created_at);
CREATE INDEX guest_session_expires ON aegistrace.guest_session (expires_at);
ALTER TABLE aegistrace.api_credential ADD COLUMN expires_at TIMESTAMPTZ;
ALTER TABLE aegistrace.api_credential ADD COLUMN guest_session_id UUID REFERENCES aegistrace.guest_session(id);
