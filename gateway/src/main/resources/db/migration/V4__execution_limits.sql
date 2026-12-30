CREATE TABLE aegistrace.execution_agent_state (
    tenant_id UUID NOT NULL,
    principal_id UUID NOT NULL,
    window_started_at TIMESTAMPTZ NOT NULL,
    window_calls INTEGER NOT NULL DEFAULT 0 CHECK (window_calls >= 0),
    PRIMARY KEY (tenant_id, principal_id),
    FOREIGN KEY (tenant_id, principal_id) REFERENCES aegistrace.principal(tenant_id, id)
);

CREATE TABLE aegistrace.execution_run (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    principal_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    calls_used INTEGER NOT NULL DEFAULT 0 CHECK (calls_used >= 0),
    FOREIGN KEY (tenant_id, principal_id, workspace_id)
        REFERENCES aegistrace.workspace_membership(tenant_id, principal_id, workspace_id)
);
CREATE INDEX execution_run_active ON aegistrace.execution_run
    (tenant_id, principal_id, expires_at);

CREATE TABLE aegistrace.execution_reservation (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    principal_id UUID NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (tenant_id, principal_id)
        REFERENCES aegistrace.execution_agent_state(tenant_id, principal_id)
);
CREATE INDEX execution_reservation_active ON aegistrace.execution_reservation
    (tenant_id, principal_id, expires_at);
