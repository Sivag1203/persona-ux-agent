import { Link, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { Empty, ErrorBox, Loading, SeverityBadge, StatusBadge } from '../components';
import { formatDate } from '../format';

const STATUS_HELP: Record<string, string> = {
  NEW: 'Present in the target version only',
  PERSISTENT: 'Present in both versions',
  FIXED: 'Gone in the target version, and the same persona revisited the same pages',
  NOT_RE_OBSERVED: 'Gone, but the page was not revisited by a persona that saw it — not claimed as fixed',
};

export function ComparePage() {
  const [params, setParams] = useSearchParams();
  const base = params.get('base') ?? '';
  const target = params.get('target') ?? '';
  const evaluations = useQuery({ queryKey: ['evaluations'], queryFn: api.evaluations });
  const comparison = useQuery({ queryKey: ['compare', base, target], queryFn: () => api.compare(base, target), enabled: !!base && !!target && base !== target });

  const ready = (evaluations.data ?? []).filter((e) => e.findingsStatus === 'READY');
  const label = (id: string) => {
    const e = ready.find((x) => x.id === id);
    return e ? `${e.target?.versionLabel ?? '?'} · ${e.journeyKeys.join(', ')} · ${formatDate(e.createdAt)}` : id;
  };
  const set = (key: string, value: string) => {
    const next = new URLSearchParams(params);
    next.set(key, value);
    setParams(next, { replace: true });
  };

  return (
    <>
      <h1>Compare versions</h1>
      <p className="lead">Match findings between two evaluations by stable fingerprints (rule + journey + page/element).</p>
      {evaluations.isPending && <Loading />}
      {evaluations.isError && <ErrorBox error={evaluations.error} />}
      {evaluations.data && (
        <form className="filters" onSubmit={(e) => e.preventDefault()} aria-label="Choose evaluations">
          <label>
            Before (base)
            <select value={base} onChange={(e) => set('base', e.target.value)}>
              <option value="">Choose…</option>
              {ready.map((e) => (
                <option key={e.id} value={e.id}>
                  {label(e.id)}
                </option>
              ))}
            </select>
          </label>
          <label>
            After (target)
            <select value={target} onChange={(e) => set('target', e.target.value)}>
              <option value="">Choose…</option>
              {ready.map((e) => (
                <option key={e.id} value={e.id}>
                  {label(e.id)}
                </option>
              ))}
            </select>
          </label>
        </form>
      )}
      {base && target && base === target && <p className="field-error">Choose two different evaluations.</p>}
      {comparison.isFetching && <Loading what="Comparing" />}
      {comparison.isError && <ErrorBox error={comparison.error} />}
      {comparison.data && (
        <>
          <ul className="counts" aria-label="Summary">
            {Object.entries(comparison.data.counts).map(([k, v]) => (
              <li key={k} className={`count count-${k}`}>
                <span className="count-n">{v}</span> <span>{k.replaceAll('_', ' ').toLowerCase()}</span>
                <span className="muted block small">{STATUS_HELP[k]}</span>
              </li>
            ))}
          </ul>
          <p className="muted small">{comparison.data.note}</p>
          {comparison.data.items.length === 0 ? (
            <Empty>No findings on either side.</Empty>
          ) : (
            <table className="table">
              <thead>
                <tr>
                  <th scope="col">Change</th>
                  <th scope="col">Severity</th>
                  <th scope="col">Finding</th>
                  <th scope="col">Pages</th>
                  <th scope="col">Before</th>
                  <th scope="col">After</th>
                </tr>
              </thead>
              <tbody>
                {comparison.data.items.map((i) => (
                  <tr key={i.fingerprint}>
                    <td>
                      <StatusBadge status={i.status} />
                    </td>
                    <td>
                      <SeverityBadge severity={i.severity} />
                    </td>
                    <td>
                      {i.title}
                      <span className="muted block small">
                        {i.ruleId} · {i.journeyKey}
                      </span>
                    </td>
                    <td className="small">{i.pages.join(', ')}</td>
                    <td>{i.base ? <Link to={`/findings/${i.base.id}`}>{i.base.publicId}</Link> : '—'}</td>
                    <td>{i.target ? <Link to={`/findings/${i.target.id}`}>{i.target.publicId}</Link> : '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
        </>
      )}
    </>
  );
}
