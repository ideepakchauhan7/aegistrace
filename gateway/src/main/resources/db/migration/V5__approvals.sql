CREATE TABLE aegistrace.approval_request (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    requester_id UUID NOT NULL,
    tool_name VARCHAR(128) NOT NULL,
    arguments_json JSONB NOT NULL,
    arguments_hash CHAR(64) NOT NULL,
    run_id UUID,
    policy_version INTEGER NOT NULL,
    rule_id VARCHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED', 'CONSUMED')),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    decided_by UUID,
    decided_at TIMESTAMPTZ,
    consumed_at TIMESTAMPTZ,
    FOREIGN KEY (tenant_id, requester_id, workspace_id)
        REFERENCES aegistrace.workspace_membership(tenant_id, principal_id, workspace_id),
    FOREIGN KEY (tenant_id, workspace_id, policy_version)
        REFERENCES aegistrace.policy_version(tenant_id, workspace_id, version),
    FOREIGN KEY (tenant_id, decided_by, workspace_id)
        REFERENCES aegistrace.workspace_membership(tenant_id, principal_id, workspace_id)
);

CREATE INDEX approval_request_scope ON aegistrace.approval_request
    (tenant_id, workspace_id, status, requested_at DESC);
