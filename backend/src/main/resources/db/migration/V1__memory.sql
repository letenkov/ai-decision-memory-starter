CREATE TABLE decisions (
    tenant_id text, id text, owner_id text NOT NULL, current_version int NOT NULL CHECK (current_version > 0),
    PRIMARY KEY (tenant_id, id)
);
CREATE INDEX by_owner ON decisions (tenant_id, owner_id);

CREATE TABLE evidence (
    tenant_id text, id text, body text NOT NULL, sha256 text NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id)
);

CREATE TABLE decision_versions (
    tenant_id text, decision_id text, version int CHECK (version > 0),
    snapshot jsonb NOT NULL, source_id text NOT NULL, review_on date NOT NULL,
    approved_by text, approved_at timestamptz, reason_for_change text, rule_version text NOT NULL,
    PRIMARY KEY (tenant_id, decision_id, version),
    FOREIGN KEY (tenant_id, decision_id) REFERENCES decisions,
    FOREIGN KEY (tenant_id, source_id) REFERENCES evidence,
    CHECK ((approved_at IS NULL) = (approved_by IS NULL)),
    CHECK (version = 1 OR coalesce(trim(reason_for_change),'') <> '')
);
ALTER TABLE decisions ADD FOREIGN KEY (tenant_id, id, current_version)
    REFERENCES decision_versions DEFERRABLE INITIALLY DEFERRED;
CREATE INDEX by_due_date ON decision_versions (tenant_id, review_on);

CREATE TABLE batches (
    tenant_id text, id uuid, decision_id text NOT NULL, version int NOT NULL,
    period date NOT NULL CHECK (extract(day FROM period) = 1), input_hash text NOT NULL,
    case_id text NOT NULL,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, decision_id, version) REFERENCES decision_versions
);

CREATE TABLE observations (
    tenant_id text, batch_id uuid, line_no int, code text NOT NULL, unit text NOT NULL,
    raw_value text NOT NULL, value numeric, source text NOT NULL, validation_error text,
    PRIMARY KEY (tenant_id, batch_id, line_no),
    FOREIGN KEY (tenant_id, batch_id) REFERENCES batches
);

CREATE TABLE reviews (
    tenant_id text, id uuid, batch_id uuid NOT NULL, rule_version text NOT NULL,
    results jsonb NOT NULL, status text NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id),
    UNIQUE (tenant_id, batch_id, rule_version),
    FOREIGN KEY (tenant_id, batch_id) REFERENCES batches
);

CREATE TABLE lessons (
    tenant_id text, id uuid, review_id uuid NOT NULL, text text NOT NULL,
    approved_by text, approved_at timestamptz,
    PRIMARY KEY (tenant_id, id),
    FOREIGN KEY (tenant_id, review_id) REFERENCES reviews
);

CREATE TABLE audit_events (
    tenant_id text, id uuid DEFAULT gen_random_uuid(), actor_id text NOT NULL,
    action text NOT NULL, entity_id text NOT NULL, version int NOT NULL,
    timestamp timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id)
);

CREATE TABLE requests (
    tenant_id text, actor_id text, operation text, key text, body_hash text NOT NULL, response jsonb NOT NULL,
    PRIMARY KEY (tenant_id, actor_id, operation, key)
);

DO $$
DECLARE t text;
BEGIN
    FOREACH t IN ARRAY ARRAY['decisions','decision_versions','evidence','batches','observations',
                              'reviews','lessons','audit_events','requests'] LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('CREATE POLICY scope ON %I TO dm_app
            USING (tenant_id = current_setting(''dm.tenant'', true))
            WITH CHECK (tenant_id = current_setting(''dm.tenant'', true))', t);
        EXECUTE format('GRANT SELECT, INSERT ON %I TO dm_app', t);
    END LOOP;
END $$;

GRANT UPDATE (approved_by, approved_at) ON decision_versions TO dm_app;
CREATE POLICY approve_once ON decision_versions AS RESTRICTIVE FOR UPDATE TO dm_app
    USING (approved_at IS NULL) WITH CHECK (approved_at IS NOT NULL);
