import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api, ApiError } from '../api';
import { Badge, CategoryLabel, Empty, ErrorBox, Icon, Loading, PageHead, PriorityBadge, ReviewBadge, SeverityBadge, TierBadge } from '../components';
import { CATEGORY, EVIDENCE_TIER, JIRA_STATUS, PRIORITY, REVIEW_STATUS, SEVERITY } from '../labels';
import { formatDate } from '../format';
import { ExportMenu } from './TestRunPage';

const FILTERS = ['run', 'severity', 'priority', 'status', 'category', 'persona', 'journey', 'tier', 'q', 'sort'] as const;

export function IssuesPage() {
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const filters = Object.fromEntries(FILTERS.map((k) => [k, params.get(k) ?? ''])) as Record<string, string>;
  const [idInput, setIdInput] = useState('');
  const [idError, setIdError] = useState<string | null>(null);

  const list = useQuery({ queryKey: ['findings', filters], queryFn: () => api.findings(filters) });
  const runs = useQuery({ queryKey: ['evaluations'], queryFn: api.evaluations });
  const personas = useQuery({ queryKey: ['personas', 'all'], queryFn: () => api.personas(true) });
  const journeys = useQuery({ queryKey: ['journeys', 'all'], queryFn: () => api.journeys(true) });

  const set = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value);
    else next.delete(key);
    setParams(next, { replace: true });
  };

  const findById = async (e: FormEvent) => {
    e.preventDefault();
    setIdError(null);
    const value = idInput.trim();
    if (!value) {
      setIdError('Enter a finding ID such as UXF-0028.');
      return;
    }
    try {
      const hit = await api.lookup(value);
      navigate(`/issues/${hit.publicId}`);
    } catch (err) {
      if (err instanceof ApiError && err.status === 400) {
        // Not an ID: use it as a text search over IDs and titles instead.
        set('q', value);
      } else {
        setIdError(err instanceof Error ? err.message : 'Lookup failed.');
      }
    }
  };

  const run = runs.data?.find((r) => r.id === filters.run);

  return (
    <>
      <PageHead
        title="Issues"
        lead="UX issues found by test runs. Sorted by priority, then severity. Click an issue to see the evidence and review it."
        actions={filters.run ? <ExportMenu evaluationId={filters.run} /> : undefined}
      />

      <form className="toolbar" role="search" aria-label="Find an issue by ID" onSubmit={findById}>
        <label className="search-box" style={{ flexDirection: 'column', alignItems: 'stretch' }}>
          Finding ID
          <span className="row">
            <input type="search" value={idInput} onChange={(e) => setIdInput(e.target.value)} placeholder="UXF-0028" aria-invalid={!!idError}
              aria-describedby={idError ? 'id-error' : undefined} />
            <button className="btn" type="submit">
              <Icon name="search" /> Find
            </button>
          </span>
        </label>
        {idError && (
          <p id="id-error" className="field-error" role="alert">
            {idError}
          </p>
        )}
      </form>

      <form className="toolbar" aria-label="Filter issues" onSubmit={(e) => e.preventDefault()}>
        <label>
          Test run
          <select value={filters.run} onChange={(e) => set('run', e.target.value)}>
            <option value="">All test runs</option>
            {runs.data?.map((r) => (
              <option key={r.id} value={r.id}>
                {(r.name ?? `${r.target?.appName ?? ''} ${r.target?.versionLabel ?? ''}`) + ' · ' + formatDate(r.createdAt)}
              </option>
            ))}
          </select>
        </label>
        <Select label="Priority" value={filters.priority} onChange={(v) => set('priority', v)} options={Object.keys(PRIORITY).map((k) => [k, `${k} — ${PRIORITY[k].help}`])} />
        <Select label="Severity" value={filters.severity} onChange={(v) => set('severity', v)} options={Object.keys(SEVERITY).map((k) => [k, SEVERITY[k].label])} />
        <Select label="Review status" value={filters.status} onChange={(v) => set('status', v)}
          options={Object.keys(REVIEW_STATUS).filter((k) => k !== 'REOPENED').map((k) => [k, k === 'OPEN' ? 'Needs review (incl. reopened)' : REVIEW_STATUS[k].label])} />
        <Select label="Category" value={filters.category} onChange={(v) => set('category', v)} options={Object.entries(CATEGORY)} />
        <Select label="Persona" value={filters.persona} onChange={(v) => set('persona', v)} options={(personas.data ?? []).map((p) => [p.definition.key, p.definition.name])} />
        <Select label="Journey" value={filters.journey} onChange={(v) => set('journey', v)} options={(journeys.data ?? []).map((j) => [j.definition.key, j.definition.name])} />
        <Select label="Evidence" value={filters.tier} onChange={(v) => set('tier', v)} options={Object.keys(EVIDENCE_TIER).map((k) => [k, EVIDENCE_TIER[k].label])} />
        <Select label="Sort by" value={filters.sort} onChange={(v) => set('sort', v)} allLabel="Priority, then severity"
          options={[['severity', 'Severity'], ['newest', 'Newest first'], ['id', 'Finding ID']]} />
        {filters.q && (
          <button type="button" className="btn btn-sm" onClick={() => set('q', '')}>
            Clear search “{filters.q}”
          </button>
        )}
      </form>

      {run && <p className="muted small">Showing issues from test run “{run.name ?? run.target?.versionLabel}” ({formatDate(run.createdAt)}).</p>}
      {list.isPending && <Loading />}
      {list.isError && <ErrorBox error={list.error} />}
      {list.data && list.data.length === 0 && <Empty title="No issues match these filters" />}
      {list.data && list.data.length > 0 && (
        <>
          <p className="muted small" role="status">
            {list.data.length} issue{list.data.length === 1 ? '' : 's'}
          </p>
          <div className="table-wrap">
            <table className="table">
              <thead>
                <tr>
                  <th scope="col">ID</th>
                  <th scope="col">Priority</th>
                  <th scope="col">Severity</th>
                  <th scope="col">Issue</th>
                  <th scope="col">Evidence</th>
                  <th scope="col">Personas</th>
                  <th scope="col">Review</th>
                  <th scope="col">Jira</th>
                </tr>
              </thead>
              <tbody>
                {list.data.map(({ finding: f, runName, targetLabel, jira }) => (
                  <tr key={f.id}>
                    <td>
                      <Link to={`/issues/${f.publicId}`}>{f.publicId}</Link>
                    </td>
                    <td>
                      <PriorityBadge priority={f.priority} overridden={f.priorityOverridden} />
                    </td>
                    <td>
                      <SeverityBadge severity={f.severity} overridden={f.severityOverridden} />
                    </td>
                    <td className="title-cell">
                      <Link to={`/issues/${f.publicId}`}>{f.title}</Link>
                      <span className="muted small block">
                        <CategoryLabel category={f.category} /> · {f.pageKey ?? '—'} · {runName ?? targetLabel}
                        {f.occurrence === 'RECURRING' ? ' · seen in an earlier run' : ''}
                      </span>
                    </td>
                    <td>
                      <TierBadge tier={f.evidenceTier} />
                    </td>
                    <td>{f.personasAffected.length}</td>
                    <td>
                      <ReviewBadge status={f.status} />
                    </td>
                    <td>{jira?.issueKey ? <Badge tone="info">{jira.issueKey}</Badge> : <span className="muted small">{JIRA_STATUS[jira?.state ?? 'NOT_EXPORTED']}</span>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </>
      )}
    </>
  );
}

function Select({ label, value, onChange, options, allLabel = 'All' }: { label: string; value: string; onChange: (v: string) => void; options: [string, string][]; allLabel?: string }) {
  return (
    <label>
      {label}
      <select value={value} onChange={(e) => onChange(e.target.value)}>
        <option value="">{allLabel}</option>
        {options.map(([k, v]) => (
          <option key={k} value={k}>
            {v}
          </option>
        ))}
      </select>
    </label>
  );
}
