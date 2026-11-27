import { Link, useParams, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api, reportUrl } from '../api';
import { Empty, ErrorBox, Loading, SeverityBadge, StatusBadge, TierBadge } from '../components';

const FILTERS: { key: string; label: string; options: string[] }[] = [
  { key: 'severity', label: 'Severity', options: ['CRITICAL', 'HIGH', 'MEDIUM', 'LOW'] },
  { key: 'category', label: 'Category', options: ['ACCESSIBILITY', 'FRICTION', 'CONTENT', 'TRUST'] },
  { key: 'tier', label: 'Evidence', options: ['MEASURED', 'HEURISTIC', 'AI'] },
  { key: 'status', label: 'Review status', options: ['OPEN', 'ACCEPTED', 'REJECTED', 'NEEDS_REVISION', 'DUPLICATE'] },
];

export function FindingsPage() {
  const { id = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const filters: Record<string, string> = {};
  for (const k of ['severity', 'category', 'tier', 'status', 'persona', 'journey']) filters[k] = params.get(k) ?? '';

  const evaluation = useQuery({ queryKey: ['evaluation', id], queryFn: () => api.evaluation(id) });
  const findings = useQuery({ queryKey: ['findings', id, filters], queryFn: () => api.findings(id, filters) });

  const setFilter = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    if (value) next.set(key, value);
    else next.delete(key);
    setParams(next, { replace: true });
  };

  return (
    <>
      <p className="crumbs">
        <Link to="/">Overview</Link> / <Link to={`/evaluations/${id}`}>Evaluation</Link> / Findings
      </p>
      <div className="page-head">
        <div>
          <h1>Findings</h1>
          <p className="lead">
            Sorted by priority. Severity and priority come from documented rules; the model never sets them.
          </p>
        </div>
        <div className="actions">
          <a className="btn" href={reportUrl(id, 'html')}>
            HTML report
          </a>
          <a className="btn" href={reportUrl(id, 'json')}>
            JSON
          </a>
        </div>
      </div>

      <form className="filters" aria-label="Filter findings" onSubmit={(e) => e.preventDefault()}>
        {FILTERS.map((f) => (
          <label key={f.key}>
            {f.label}
            <select value={filters[f.key]} onChange={(e) => setFilter(f.key, e.target.value)}>
              <option value="">All</option>
              {f.options.map((o) => (
                <option key={o} value={o}>
                  {o.replace('_', ' ').toLowerCase()}
                </option>
              ))}
            </select>
          </label>
        ))}
        <label>
          Persona
          <select value={filters.persona} onChange={(e) => setFilter('persona', e.target.value)}>
            <option value="">All</option>
            {evaluation.data?.personaKeys.map((p) => (
              <option key={p} value={p}>
                {p}
              </option>
            ))}
          </select>
        </label>
        <label>
          Journey
          <select value={filters.journey} onChange={(e) => setFilter('journey', e.target.value)}>
            <option value="">All</option>
            {evaluation.data?.journeyKeys.map((j) => (
              <option key={j} value={j}>
                {j}
              </option>
            ))}
          </select>
        </label>
      </form>

      {findings.isPending && <Loading />}
      {findings.isError && <ErrorBox error={findings.error} />}
      {findings.data && findings.data.length === 0 && <Empty>No findings match these filters.</Empty>}
      {findings.data && findings.data.length > 0 && (
        <>
          <p className="muted small" role="status">
            {findings.data.length} finding{findings.data.length === 1 ? '' : 's'}
          </p>
          <table className="table findings-table">
            <thead>
              <tr>
                <th scope="col">ID</th>
                <th scope="col">Severity</th>
                <th scope="col">Finding</th>
                <th scope="col">Evidence</th>
                <th scope="col">Personas</th>
                <th scope="col">Priority</th>
                <th scope="col">Review</th>
              </tr>
            </thead>
            <tbody>
              {findings.data.map((f) => (
                <tr key={f.id}>
                  <td>
                    <Link to={`/findings/${f.id}`}>{f.publicId}</Link>
                  </td>
                  <td>
                    <SeverityBadge severity={f.severity} />
                  </td>
                  <td>
                    <Link to={`/findings/${f.id}`}>{f.title}</Link>
                    <span className="muted block small">
                      {f.category.toLowerCase()} · {f.ruleId}
                      {f.wcagRefs.length ? ` · WCAG ${f.wcagRefs.join(', ')}` : ''} · {f.pageKey}
                      {f.aiExplanation ? ' · has AI explanation' : ''}
                    </span>
                  </td>
                  <td>
                    <TierBadge tier={f.evidenceTier} confidence={f.confidence} />
                  </td>
                  <td>{f.personasAffected.length}</td>
                  <td>{f.priorityScore.toFixed(1)}</td>
                  <td>
                    <StatusBadge status={f.status} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </>
      )}
    </>
  );
}
