-- Human-controlled severity/priority, lifecycle additions and cross-run recurrence.
-- Existing findings are backfilled: suggested values = rule output, current values = suggested.

alter table finding add column suggested_severity text;
alter table finding add column priority text;
alter table finding add column suggested_priority text;
alter table finding add column severity_overridden boolean not null default false;
alter table finding add column priority_overridden boolean not null default false;
alter table finding add column occurrence text not null default 'NEW';
alter table finding add column previous_finding_id bigint references finding(id) on delete set null;

update finding set suggested_severity = severity;
update finding set suggested_priority = case
    when priority_score >= 45 then 'P0'
    when priority_score >= 34 then 'P1'
    when priority_score >= 24 then 'P2'
    else 'P3' end;
update finding set priority = suggested_priority;

alter table finding alter column suggested_severity set not null;
alter table finding alter column suggested_priority set not null;
alter table finding alter column priority set not null;
alter table finding add constraint finding_severity_chk check (severity in ('CRITICAL', 'HIGH', 'MEDIUM', 'LOW'));
alter table finding add constraint finding_priority_chk check (priority in ('P0', 'P1', 'P2', 'P3'));

create index finding_fingerprint_idx on finding(fingerprint);
create index finding_status_idx on finding(status);

-- Classification changes are audited in the same append-only history as status decisions.
alter table review_event add column field text;
alter table review_event add column old_value text;
alter table review_event add column new_value text;

-- Optional human-friendly run name.
alter table evaluation add column name text;
