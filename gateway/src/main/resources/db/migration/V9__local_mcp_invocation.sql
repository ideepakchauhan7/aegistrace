CREATE TABLE aegistrace.local_mcp_invocation (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    principal_id UUID NOT NULL,
    reservation_id UUID NOT NULL,
    started_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (tenant_id, principal_id, workspace_id)
        REFERENCES aegistrace.workspace_membership(tenant_id, principal_id, workspace_id)
);

CREATE INDEX local_mcp_invocation_owner ON aegistrace.local_mcp_invocation
    (tenant_id, workspace_id, principal_id, expires_at);
