-- Preserve the actor's role as it was when an audit record was written. Existing rows stay NULL and are shown as unknown.
ALTER TABLE activity_logs
  ADD COLUMN actor_role VARCHAR(30) NULL AFTER actor_id;
