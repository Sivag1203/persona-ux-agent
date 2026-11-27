-- Jira export with duplicate prevention.
-- correlation_key = 'uxa-' + first 20 hex chars of sha256(app name | journey key | finding fingerprint): the same UX issue
-- in later runs of the same application maps to the same key (and therefore the same Jira issue). It is also written to
-- the Jira issue as a label so the issue can be found in Jira after an ambiguous outcome.
alter table finding add column correlation_key text;
update finding f set correlation_key = 'uxa-' || substr(encode(sha256(convert_to(t.app_name || '|' || f.journey_key || '|' || f.fingerprint, 'UTF8')), 'hex'), 1, 20)
from evaluation e join target_version t on t.id = e.target_version_id
where e.id = f.evaluation_id;
create index finding_correlation_idx on finding(correlation_key);

-- One row per correlation key (primary key = uniqueness). State machine:
-- PENDING (one exporter holds the claim) -> LINKED | FAILED | NEEDS_RECONCILIATION; LINKED -> INVALID_LINK when the issue is gone.
create table jira_issue (
    correlation_key   text primary key,
    state             text not null check (state in ('PENDING', 'LINKED', 'FAILED', 'NEEDS_RECONCILIATION', 'INVALID_LINK')),
    issue_key         text,
    issue_id          text,
    issue_url         text,
    project_key       text,
    reused            boolean not null default false,
    first_finding_id  bigint references finding(id) on delete set null,
    claimed_by        text,
    claimed_at        timestamptz,
    attempts          int not null default 0,
    last_error        text,
    created_at        timestamptz not null default now(),
    updated_at        timestamptz not null default now(),
    last_verified_at  timestamptz
);
-- The V1 jira_export table was never used; it is kept (no destructive migration) and superseded by jira_issue.
