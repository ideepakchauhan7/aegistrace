CREATE TABLE aegistrace.policy_set (
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    active_version INTEGER,
    PRIMARY KEY (tenant_id, workspace_id),
    FOREIGN KEY (tenant_id, workspace_id) REFERENCES aegistrace.workspace(tenant_id, id)
);

CREATE TABLE aegistrace.policy_version (
    tenant_id UUID NOT NULL,
    workspace_id UUID NOT NULL,
    version INTEGER NOT NULL CHECK (version > 0),
    source_yaml TEXT NOT NULL,
    created_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, workspace_id, version),
    FOREIGN KEY (tenant_id, workspace_id) REFERENCES aegistrace.policy_set(tenant_id, workspace_id),
    FOREIGN KEY (tenant_id, created_by) REFERENCES aegistrace.principal(tenant_id, id)
);

CREATE FUNCTION aegistrace.reject_policy_version_change() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Policy versions are immutable';
END;
$$;

CREATE TRIGGER policy_version_immutable
BEFORE UPDATE OR DELETE ON aegistrace.policy_version
FOR EACH ROW EXECUTE FUNCTION aegistrace.reject_policy_version_change();
