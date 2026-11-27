import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { Empty, ErrorBox, Loading, StatusBadge } from '../components';
import { formatDate } from '../format';

export function OverviewPage() {
  const status = useQuery({ queryKey: ['status'], queryFn: api.status, refetchInterval: 15000 });
  const evaluations = useQuery({ queryKey: ['evaluations'], queryFn: api.evaluations, refetchInterval: 5000 });

  return (
    <>
      <div className="page-head">
        <div>
          <h1>Overview</h1>
          <p className="lead">
            Run personas through real browser journeys, inspect evidence-backed findings, and review them.
          </p>
        </div>
        <Link className="btn btn-primary" to="/evaluations/new">
          New evaluation
        </Link>
      </div>

      <section aria-labelledby="status-h" className="panel">
        <h2 id="status-h">System status</h2>
        {status.isPending && <Loading what="Checking services" />}
        {status.isError && <ErrorBox error={status.error} />}
        {status.data && (
          <>
            <ul className="checks">
              {status.data.checks.map((c) => (
                <li key={c.name}>
                  <StatusBadge status={c.status} /> <strong>{c.name}</strong> <span className="muted">{c.detail}</span>
                </li>
              ))}
            </ul>
            <p className="muted small">
              AI: {status.data.ai.configured ? 'configured' : 'not configured'} · action model {status.data.ai.actionModel} ·{' '}
              {status.data.ai.callsToday} of {status.data.ai.callsPerDay} daily calls used ({status.data.ai.remainingToday} left) ·
              default mode {status.data.ai.defaultMode}
              {status.data.ai.lastError ? ` · last AI problem: ${status.data.ai.lastError}` : ''}
            </p>
          </>
        )}
      </section>

      <section aria-labelledby="recent-h" className="panel">
        <h2 id="recent-h">Recent evaluations</h2>
        {evaluations.isPending && <Loading />}
        {evaluations.isError && <ErrorBox error={evaluations.error} />}
        {evaluations.data && evaluations.data.length === 0 && (
          <Empty>
            No evaluations yet. <Link to="/evaluations/new">Start the first one</Link>.
          </Empty>
        )}
        {evaluations.data && evaluations.data.length > 0 && (
          <table className="table">
            <thead>
              <tr>
                <th scope="col">Started</th>
                <th scope="col">Target</th>
                <th scope="col">Journeys</th>
                <th scope="col">Mode</th>
                <th scope="col">Runs</th>
                <th scope="col">Status</th>
                <th scope="col">Findings</th>
              </tr>
            </thead>
            <tbody>
              {evaluations.data.map((e) => {
                const ok = e.runs.filter((r) => r.status === 'SUCCEEDED').length;
                const total = Object.values(e.findingCounts).reduce((a, b) => a + b, 0);
                return (
                  <tr key={e.id}>
                    <td>
                      <Link to={`/evaluations/${e.id}`}>{formatDate(e.createdAt)}</Link>
                    </td>
                    <td>{e.target ? `${e.target.appName} ${e.target.versionLabel}` : '—'}</td>
                    <td>{e.journeyKeys.join(', ')}</td>
                    <td>{e.mode}</td>
                    <td>
                      {ok}/{e.runs.length} succeeded
                    </td>
                    <td>
                      <StatusBadge status={e.status} />
                    </td>
                    <td>{e.findingsStatus === 'READY' ? <Link to={`/evaluations/${e.id}/findings`}>{total} findings</Link> : e.findingsStatus}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        )}
      </section>
    </>
  );
}
