-- Personas and journeys become manageable: immutable versions (edit = new row), an active flag per key, and the source
-- (SEED = shipped YAML, USER = created/edited in the dashboard). Rows are never deleted, so old runs stay interpretable.
alter table persona add column active boolean not null default true;
alter table persona add column source text not null default 'SEED';
alter table persona add column created_by text;
alter table journey add column active boolean not null default true;
alter table journey add column source text not null default 'SEED';
alter table journey add column created_by text;

-- Targets created from a tester-entered website address are EXTERNAL; configured demo targets are DEMO.
alter table target_version add column kind text not null default 'DEMO';
alter table target_version add column created_by text;
