import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { useAuth } from '../auth';
import { Empty, ErrorBox, Icon, Loading, PageHead, RunBadge } from '../components';
import { MODE } from '../labels';
import { duration, formatDate } from '../format';

export function TestRunsPage() {
  const { hasRole } = useAuth();
  const runs = useQuery({ queryKey: ['evaluations'], queryFn: api.evaluations, refetchInterval: 5000 });
  return (
    <>
      <PageHead
        title="UX test runs"
        lead="Each test run sends the selected personas through a journey (or an exploration) in a real browser."
        actions={
          hasRole('TESTER') && (
            <Link className="btn btn-primary" to="/test-runs/new">
              <Icon name="plus" /> New UX test run
            </Link>
          )
        }
      />
      {runs.isPending && <Loading />}
      {runs.isError && <ErrorBox error={runs.error} />}
      {runs.data && runs.data.length === 0 && <Empty title="No test runs yet">Start one with “New UX test run”.</Empty>}
      {runs.data && runs.data.length > 0 && (
        <div className="table-wrap">
          <table className="table">
            <thead>
              <tr>
                <th scope="col">Test run</th>
                <th scope="col">Target</th>
                <th scope="col">Mode</th>
                <th scope="col">Started</th>
                <th scope="col">Duration</th>
                <th scope="col">Personas completed</th>
                <th scope="col">Issues</th>
                <th scope="col">Status</th>
              </tr>
            </thead>
            <tbody>
              {runs.data.map((e) => {
                const issues = Object.values(e.findingCounts).reduce((a, b) => a + b, 0);
                return (
                  <tr key={e.id}>
                    <td className="title-cell">
                      <Link to={`/test-runs/${e.id}`}>{e.name ?? e.journeyKeys.join(', ')}</Link>
                    </td>
                    <td>{e.target ? `${e.target.appName} — ${e.target.versionLabel}` : '—'}</td>
                    <td>{MODE[e.mode] ?? e.mode}</td>
                    <td>{formatDate(e.createdAt)}</td>
                    <td>{duration(e.startedAt, e.finishedAt)}</td>
                    <td>
                      {e.runs.filter((r) => r.status === 'SUCCEEDED').length} of {e.runs.length}
                    </td>
                    <td>{e.findingsStatus === 'READY' ? <Link to={`/issues?run=${e.id}`}>{issues}</Link> : '—'}</td>
                    <td>
                      <RunBadge status={e.status} />
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </>
  );
}
