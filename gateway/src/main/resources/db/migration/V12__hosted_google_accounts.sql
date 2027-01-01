CREATE TABLE aegistrace.hosted_google_account (
    id UUID PRIMARY KEY,
    google_subject VARCHAR(255) NOT NULL UNIQUE,
    tenant_id UUID NOT NULL UNIQUE,
    workspace_id UUID NOT NULL UNIQUE,
    principal_id UUID NOT NULL UNIQUE,
    email VARCHAR(320) NOT NULL,
    display_name VARCHAR(160) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (tenant_id, principal_id, workspace_id)
        REFERENCES aegistrace.workspace_membership(tenant_id, principal_id, workspace_id)
);
