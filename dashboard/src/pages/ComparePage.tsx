import { Link, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { Badge, Empty, ErrorBox, Loading, PageHead, SeverityBadge } from '../components';
import { formatDate } from '../format';

const STATUS: Record<string, { label: string; tone: string; help: string }> = {
  NEW: { label: 'New', tone: 'bad', help: 'Only in the later test run.' },
  PERSISTENT: { label: 'Still present', tone: 'warn', help: 'Found in both test runs.' },
  FIXED: { label: 'Fixed', tone: 'ok', help: 'Gone, and the same persona revisited the same pages.' },
  NOT_RE_OBSERVED: { label: 'Not re-checked', tone: 'neutral', help: 'Gone, but the page was not revisited by a persona that saw it — not claimed as fixed.' },
};

export function ComparePage() {
  const [params, setParams] = useSearchParams();
  const base = params.get('base') ?? '';
  const target = params.get('target') ?? '';
  const runs = useQuery({ queryKey: ['evaluations'], queryFn: api.evaluations });
  const comparison = useQuery({ queryKey: ['compare', base, target], queryFn: () => api.compare(base, target), enabled: !!base && !!target && base !== target });
  const ready = (runs.data ?? []).filter((e) => e.findingsStatus === 'READY');
  const name = (id: string) => {
    const e = ready.find((x) => x.id === id);
    return e ? `${e.name ?? `${e.target?.appName} — ${e.target?.versionLabel}`} · ${formatDate(e.createdAt)}` : id;
  };
  const set = (k: string, v: string) => {
    const next = new URLSearchParams(params);
    next.set(k, v);
    setParams(next, { replace: true });
  };

  return (
    <>
      <PageHead title="Compare test runs" lead="See which issues are new, still present or fixed between two test runs (for example before and after a release)." />
      {runs.isPending && <Loading />}
      {runs.isError && <ErrorBox error={runs.error} />}
      {runs.data && (
        <form className="toolbar" onSubmit={(e) => e.preventDefault()} aria-label="Choose test runs">
          <label>
            Before
            <select value={base} onChange={(e) => set('base', e.target.value)}>
              <option value="">Choose a test run…</option>
              {ready.map((e) => <option key={e.id} value={e.id}>{name(e.id)}</option>)}
            </select>
          </label>
          <label>
            After
            <select value={target} onChange={(e) => set('target', e.target.value)}>
              <option value="">Choose a test run…</option>
              {ready.map((e) => <option key={e.id} value={e.id}>{name(e.id)}</option>)}
            </select>
          </label>
        </form>
      )}
      {base && target && base === target && <p className="field-error">Choose two different test runs.</p>}
      {comparison.isFetching && <Loading what="Comparing" />}
      {comparison.isError && <ErrorBox error={comparison.error} />}
      {comparison.data && (
        <>
          <section className="metrics" aria-label="Summary">
            {Object.entries(comparison.data.counts).map(([k, v]) => (
              <div key={k} className="metric">
                <div className="metric-value">{v}</div>
                <div className="metric-label">{STATUS[k]?.label ?? k}</div>
                <div className="small muted">{STATUS[k]?.help}</div>
              </div>
            ))}
          </section>
          {comparison.data.items.length === 0 ? (
            <Empty title="No issues in either test run" />
          ) : (
            <div className="table-wrap">
              <table className="table">
                <thead>
                  <tr>
                    <th scope="col">Change</th>
                    <th scope="col">Severity</th>
                    <th scope="col">Issue</th>
                    <th scope="col">Pages</th>
                    <th scope="col">Before</th>
                    <th scope="col">After</th>
                  </tr>
                </thead>
                <tbody>
                  {comparison.data.items.map((i) => (
                    <tr key={i.fingerprint}>
                      <td><Badge tone={STATUS[i.status]?.tone}>{STATUS[i.status]?.label ?? i.status}</Badge></td>
                      <td><SeverityBadge severity={i.severity} /></td>
                      <td className="title-cell">{i.title}<span className="muted small block">{i.journeyKey}</span></td>
                      <td className="small">{i.pages.join(', ')}</td>
                      <td>{i.base ? <Link to={`/issues/${i.base.publicId}`}>{i.base.publicId}</Link> : '—'}</td>
                      <td>{i.target ? <Link to={`/issues/${i.target.publicId}`}>{i.target.publicId}</Link> : '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </>
      )}
    </>
  );
}
