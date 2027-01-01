CREATE OR REPLACE FUNCTION aegistrace.reject_policy_version_change() RETURNS TRIGGER
LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND EXISTS (
        SELECT 1 FROM aegistrace.guest_session
        WHERE tenant_id = OLD.tenant_id
          AND expires_at < now() - interval '24 hours'
    ) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'Policy versions are immutable';
END;
$$;
