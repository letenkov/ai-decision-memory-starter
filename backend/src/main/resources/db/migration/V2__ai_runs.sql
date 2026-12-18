CREATE TABLE ai_runs (
    tenant_id text,
    id uuid,
    operation text NOT NULL,
    subject_id text NOT NULL,
    provider text NOT NULL,
    model text NOT NULL,
    prompt_version text NOT NULL,
    latency_ms bigint NOT NULL CHECK (latency_ms >= 0),
    input_tokens int NOT NULL CHECK (input_tokens >= 0),
    output_tokens int NOT NULL CHECK (output_tokens >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (tenant_id, id)
);
CREATE INDEX by_ai_subject ON ai_runs (tenant_id, subject_id, created_at);
ALTER TABLE ai_runs ENABLE ROW LEVEL SECURITY;
CREATE POLICY scope ON ai_runs TO dm_app
    USING (tenant_id = current_setting('dm.tenant', true))
    WITH CHECK (tenant_id = current_setting('dm.tenant', true));
GRANT SELECT, INSERT ON ai_runs TO dm_app;
