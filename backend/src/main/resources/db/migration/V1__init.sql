-- UX Testing Agent — initial schema. JSON documents are stored as jsonb; lists as jsonb arrays.

create table persona (
    id          bigserial primary key,
    key         text not null,
    version     int  not null,
    name        text not null,
    definition  jsonb not null,
    checksum    text not null,
    created_at  timestamptz not null default now(),
    unique (key, version)
);

create table journey (
    id          bigserial primary key,
    key         text not null,
    version     int  not null,
    name        text not null,
    definition  jsonb not null,
    checksum    text not null,
    created_at  timestamptz not null default now(),
    unique (key, version)
);

create table target_version (
    id                bigserial primary key,
    app_name          text not null,
    version_label     text not null,
    base_url          text not null unique,
    allowed_origins   jsonb not null,
    synthetic_content boolean not null default true,
    created_at        timestamptz not null default now()
);

create table evaluation (
    id                 uuid primary key,
    target_version_id  bigint not null references target_version(id),
    mode               text not null,
    status             text not null,
    journey_keys       jsonb not null,
    persona_keys       jsonb not null,
    config_snapshot    jsonb not null,
    findings_status    text not null default 'PENDING',
    findings_message   text,
    cancel_requested   boolean not null default false,
    created_at         timestamptz not null default now(),
    started_at         timestamptz,
    finished_at        timestamptz
);

create table run (
    id                 uuid primary key,
    evaluation_id      uuid not null references evaluation(id) on delete cascade,
    persona_key        text not null,
    persona_version    int  not null,
    journey_key        text not null,
    journey_version    int  not null,
    persona_snapshot   jsonb not null,
    journey_snapshot   jsonb not null,
    status             text not null,
    outcome_detail     text,
    highest_milestone  int not null default 0,
    milestones_total   int not null default 0,
    step_count         int not null default 0,
    llm_calls          int not null default 0,
    ai_fallbacks       int not null default 0,
    tokens_in          int not null default 0,
    tokens_out         int not null default 0,
    error_code         text,
    error_message      text,
    created_at         timestamptz not null default now(),
    started_at         timestamptz,
    finished_at        timestamptz
);
create index run_evaluation_idx on run(evaluation_id);

create table artifact (
    id             uuid primary key,
    run_id         uuid not null references run(id) on delete cascade,
    kind           text not null,
    relative_path  text not null,
    sha256         text not null,
    content_type   text not null,
    bytes          bigint not null,
    created_at     timestamptz not null default now()
);
create index artifact_run_idx on artifact(run_id);

create table run_step (
    id                     bigserial primary key,
    run_id                 uuid not null references run(id) on delete cascade,
    seq                    int not null,
    started_at             timestamptz not null,
    duration_ms            int not null,
    url                    text,
    page_key               text,
    action_type            text not null,
    action_args            jsonb not null,
    decision_source        text not null,
    rationale              text,
    rationale_source       text,
    outcome                text not null,
    outcome_detail         text,
    signals                jsonb not null,
    screenshot_artifact_id uuid references artifact(id) on delete set null,
    unique (run_id, seq)
);

create table observation (
    id                 bigserial primary key,
    run_id             uuid not null references run(id) on delete cascade,
    step_seq           int,
    type               text not null,
    tier               text not null,
    page_key           text,
    target_descriptor  text,
    summary            text not null,
    data               jsonb not null,
    artifact_id        uuid references artifact(id) on delete set null,
    created_at         timestamptz not null default now()
);
create index observation_run_idx on observation(run_id);

create sequence finding_public_seq;

create table finding (
    id                 bigserial primary key,
    public_id          text not null unique,
    evaluation_id      uuid not null references evaluation(id) on delete cascade,
    fingerprint        text not null,
    journey_key        text not null,
    page_key           text,
    title              text not null,
    category           text not null,
    rule_id            text not null,
    wcag_refs          jsonb not null,
    description        text not null,
    user_impact        text not null,
    suggested_fix      text not null,
    text_source        text not null,
    ai_explanation     jsonb,
    severity           text not null,
    priority_score     numeric(6,2) not null,
    score_breakdown    jsonb not null,
    confidence         numeric(4,2) not null,
    evidence_tier      text not null,
    personas_affected  jsonb not null,
    occurrences        int not null,
    status             text not null default 'OPEN',
    duplicate_of_id    bigint references finding(id) on delete set null,
    revision           int not null default 0,
    version            int not null default 0,
    created_at         timestamptz not null default now(),
    updated_at         timestamptz not null default now(),
    unique (evaluation_id, fingerprint)
);
create index finding_evaluation_idx on finding(evaluation_id);

create table finding_evidence (
    finding_id      bigint not null references finding(id) on delete cascade,
    observation_id  bigint not null references observation(id) on delete cascade,
    run_id          uuid not null,
    persona_key     text not null,
    step_seq        int,
    primary key (finding_id, observation_id)
);

create table review_event (
    id           bigserial primary key,
    finding_id   bigint not null references finding(id) on delete cascade,
    action       text not null,
    from_status  text not null,
    to_status    text not null,
    reviewer     text not null,
    comment      text,
    created_at   timestamptz not null default now()
);
create index review_event_finding_idx on review_event(finding_id);

create table llm_call (
    id                bigserial primary key,
    evaluation_id     uuid,
    run_id            uuid,
    step_seq          int,
    purpose           text not null,
    model             text not null,
    prompt_version    text not null,
    prompt_hash       text not null,
    tokens_in         int,
    tokens_out        int,
    latency_ms        int,
    status            text not null,
    error             text,
    response_excerpt  text,
    created_at        timestamptz not null default now()
);
create index llm_call_created_idx on llm_call(created_at);

create table jira_export (
    finding_id    bigint primary key references finding(id) on delete cascade,
    issue_key     text not null,
    issue_url     text not null,
    payload_hash  text not null,
    exported_at   timestamptz not null default now()
);
