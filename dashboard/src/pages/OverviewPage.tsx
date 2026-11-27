import { Link } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { useAuth } from '../auth';
import { Empty, ErrorBox, Icon, Loading, PageHead, PriorityBadge, ReviewBadge, RunBadge, SeverityBadge } from '../components';
import { formatDate } from '../format';

export function OverviewPage() {
  const { hasRole } = useAuth();
  const overview = useQuery({ queryKey: ['overview'], queryFn: api.overview, refetchInterval: 10000 });
  const runs = useQuery({ queryKey: ['evaluations'], queryFn: api.evaluations, refetchInterval: 8000 });

  if (overview.isPending) return <Loading />;
  if (overview.isError) return <ErrorBox error={overview.error} />;
  const o = overview.data;
  const noData = o.totalRuns === 0;

  return (
    <>
      <PageHead title="Overview" lead="What needs attention across your UX test runs." />
      {noData ? (
        <Empty title="No UX test runs yet">
          <p>
            Start with the bundled <strong>Pinecone Demo Shop</strong>: choose a journey and a few personas, then watch each persona work through it in a
            real browser.
          </p>
          {hasRole('TESTER') && (
            <Link className="btn btn-primary" to="/test-runs/new">
              <Icon name="plus" /> New UX test run
            </Link>
          )}
        </Empty>
      ) : (
        <>
          <section aria-label="Issue summary" className="metrics">
            <Link className="metric alert" to="/issues?status=OPEN">
              <div className="metric-value">{o.needsReview}</div>
              <div className="metric-label">Issues awaiting review</div>
            </Link>
            <Link className="metric" to="/issues?priority=P0">
              <div className="metric-value">{o.highPriorityOpen}</div>
              <div className="metric-label">Open P0/P1 issues</div>
            </Link>
            <Link className="metric" to="/issues">
              <div className="metric-value">{o.openIssues}</div>
              <div className="metric-label">Open issues (not rejected or fixed)</div>
            </Link>
            <Link className="metric" to="/issues?status=ACCEPTED">
              <div className="metric-value">{o.acceptedNotFixed}</div>
              <div className="metric-label">Accepted, not yet fixed</div>
            </Link>
            <Link className="metric" to="/test-runs">
              <div className="metric-value">{o.activeRuns}</div>
              <div className="metric-label">Test runs in progress</div>
            </Link>
          </section>
          <p className="muted small" style={{ marginTop: -8 }}>
            Counts use the latest finished test run of each target, so re-running a test does not double-count issues.
          </p>

          <div className="grid-2">
            <section className="panel" aria-labelledby="top-h">
              <div className="panel-head">
                <h2 id="top-h">Highest-priority open issues</h2>
                <Link to="/issues">All issues</Link>
              </div>
              {o.topIssues.length === 0 ? (
                <p className="muted">No open issues in the latest runs.</p>
              ) : (
                <div className="table-wrap">
                  <table className="table">
                    <thead>
                      <tr>
                        <th scope="col">ID</th>
                        <th scope="col">Issue</th>
                        <th scope="col">Priority</th>
                        <th scope="col">Severity</th>
                        <th scope="col">Status</th>
                      </tr>
                    </thead>
                    <tbody>
                      {o.topIssues.map((i) => (
                        <tr key={i.id}>
                          <td>
                            <Link to={`/issues/${i.publicId}`}>{i.publicId}</Link>
                          </td>
                          <td className="title-cell">
                            <Link to={`/issues/${i.publicId}`}>{i.title}</Link>
                          </td>
                          <td>
                            <PriorityBadge priority={i.priority} />
                          </td>
                          <td>
                            <SeverityBadge severity={i.severity} />
                          </td>
                          <td>
                            <ReviewBadge status={i.status} />
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </section>

            <section className="panel" aria-labelledby="act-h">
              <h2 id="act-h">Recent activity</h2>
              {o.activity.length === 0 ? (
                <p className="muted">No activity yet.</p>
              ) : (
                <ul className="history">
                  {o.activity.map((a, idx) => (
                    <li key={idx}>
                      <Link to={a.link}>{a.text}</Link>
                      <span className="muted small block">{formatDate(a.at)}</span>
                    </li>
                  ))}
                </ul>
              )}
            </section>
          </div>

          <section className="panel" aria-labelledby="runs-h">
            <div className="panel-head">
              <h2 id="runs-h">Recent test runs</h2>
              <Link to="/test-runs">All test runs</Link>
            </div>
            {runs.data && (
              <div className="table-wrap">
                <table className="table">
                  <thead>
                    <tr>
                      <th scope="col">Test run</th>
                      <th scope="col">Started</th>
                      <th scope="col">Personas completed</th>
                      <th scope="col">Status</th>
                    </tr>
                  </thead>
                  <tbody>
                    {runs.data.slice(0, 6).map((e) => (
                      <tr key={e.id}>
                        <td className="title-cell">
                          <Link to={`/test-runs/${e.id}`}>{e.name ?? `${e.target?.appName ?? 'Target'} — ${e.target?.versionLabel ?? ''}`}</Link>
                          <span className="muted small block">{e.journeyKeys.join(', ')}</span>
                        </td>
                        <td>{formatDate(e.createdAt)}</td>
                        <td>
                          {e.runs.filter((r) => r.status === 'SUCCEEDED').length} of {e.runs.length}
                        </td>
                        <td>
                          <RunBadge status={e.status} />
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </section>
        </>
      )}
    </>
  );
}
