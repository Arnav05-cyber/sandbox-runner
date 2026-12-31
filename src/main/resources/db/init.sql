CREATE TYPE status AS ENUM ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED', 'TIMED_OUT', 'OOM_KILLED');

CREATE TABLE IF NOT EXISTS jobs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    code TEXT NOT NULL,
    memory_limit_mb BIGINT NOT NULL,
    cpu_cores DOUBLE PRECISION NOT NULL,
    timeout_seconds BIGINT NOT NULL,
    status status NOT NULL DEFAULT 'PENDING',
    stdout TEXT,
    stderr TEXT,
    exit_code INT,
    duration_ms BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    finished_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_jobs_pending_created_at
    ON jobs (created_at ASC)
    WHERE status = 'PENDING';