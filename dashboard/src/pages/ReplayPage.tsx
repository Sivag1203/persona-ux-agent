import { useEffect, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api, artifactUrl, TERMINAL_RUN } from '../api';
import { useAuth } from '../auth';
import { Badge, ErrorBox, Loading, PageHead, RunBadge } from '../components';
import { STEP_RESULT } from '../labels';

export function ReplayPage() {
  const { id = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const { hasRole } = useAuth();
  const replay = useQuery({
    queryKey: ['replay', id],
    queryFn: () => api.replay(id),
    refetchInterval: (q) => (q.state.data && TERMINAL_RUN.includes(q.state.data.run.status) ? false : 2000),
  });
  const steps = replay.data?.steps ?? [];
  const requested = Number(params.get('step'));
  const [index, setIndex] = useState(0);

  useEffect(() => {
    if (!steps.length) return;
    const i = steps.findIndex((s) => s.seq === requested);
    setIndex(i >= 0 ? i : 0);
  }, [requested, steps.length]); // eslint-disable-line react-hooks/exhaustive-deps

  const go = (i: number) => {
    const next = Math.max(0, Math.min(steps.length - 1, i));
    setIndex(next);
    setParams({ step: String(steps[next].seq) }, { replace: true });
  };

  if (replay.isPending) return <Loading />;
  if (replay.isError) return <ErrorBox error={replay.error} />;
  const { run, persona, journey } = replay.data;
  const step = steps[Math.min(index, steps.length - 1)];
  const tone = (r: string) => STEP_RESULT[r]?.tone ?? 'neutral';
  const issueCount = steps.reduce((n, s) => n + s.issues.length, 0);

  return (
    <>
      <PageHead
        crumbs={<><Link to="/test-runs">Test runs</Link> / <Link to={`/test-runs/${run.evaluationId}`}>Test run</Link> / Replay steps</>}
        title={<>{persona.name}: {journey.name ?? run.journeyKey} <RunBadge status={run.status} /></>}
        lead={`${persona.title} · ${persona.browser.zoomDescription} zoom · ${persona.input.keyboardOnly ? 'keyboard only' : 'mouse and keyboard'} · ${steps.length} steps · ${issueCount} issue observation(s)`}
      />
      {run.outcomeDetail && <p className="notice">{run.outcomeDetail}</p>}
      {steps.length === 0 ? (
        <p className="muted">No steps recorded yet.</p>
      ) : (
        <div className="replay">
          <nav className="timeline" aria-label="Recorded steps">
            <ol>
              {steps.map((s, i) => (
                <li key={s.seq}>
                  <button type="button" className="step-btn" aria-current={i === index ? 'step' : undefined} onClick={() => go(i)}>
                    <span className="step-num">{s.seq}</span>
                    <span className="step-text">
                      <span className={`dot dot-${s.issues.length && tone(s.result) === 'ok' ? 'warn' : tone(s.result)}`} aria-hidden="true" />
                      {s.action}
                      <span className="step-sub">
                        {STEP_RESULT[s.result]?.label ?? s.result}
                        {s.issues.length > 0 ? ` · ${s.issues.length} issue${s.issues.length === 1 ? '' : 's'} found` : ''}
                      </span>
                      {s.explanation && s.result !== 'PASSED' && <span className="step-sub">{s.explanation}</span>}
                    </span>
                  </button>
                </li>
              ))}
            </ol>
          </nav>

          {step && (
            <section className="panel" aria-labelledby="step-h" style={{ margin: 0 }}>
              <div className="spread">
                <button className="btn btn-sm" onClick={() => go(index - 1)} disabled={index === 0}>
                  ← Previous
                </button>
                <h2 id="step-h" style={{ margin: 0 }}>
                  Step {step.seq} — {step.action}
                </h2>
                <button className="btn btn-sm" onClick={() => go(index + 1)} disabled={index === steps.length - 1}>
                  Next →
                </button>
              </div>
              <p style={{ marginTop: 10 }}>
                <Badge tone={tone(step.result)}>{STEP_RESULT[step.result]?.label ?? step.result}</Badge>{' '}
                {step.explanation && step.result !== 'PASSED' ? step.explanation : null}
              </p>
              {step.screenshotArtifactId ? (
                <div className="shot">
                  <img src={artifactUrl(step.screenshotArtifactId)} alt={`Page '${step.pageKey}' just before step ${step.seq}`} />
                </div>
              ) : (
                <p className="muted">No screenshot for this step.</p>
              )}
              <p className="muted small">Screenshot taken just before this step. Page: {step.pageKey ?? '—'} · decided by: {step.decidedBy}</p>

              {step.issues.length > 0 && (
                <section aria-labelledby="issues-h">
                  <h3 id="issues-h">Issues found at this step</h3>
                  <ul>
                    {step.issues.map((i, n) => (
                      <li key={n}>
                        {i.text}{' '}
                        {i.findingPublicId && <Link to={`/issues/${i.findingPublicId}`}>{i.findingPublicId}</Link>}
                      </li>
                    ))}
                  </ul>
                </section>
              )}
              {hasRole('ADMIN') && <Diagnostics runId={id} seq={step.seq} />}
            </section>
          )}
        </div>
      )}
    </>
  );
}

/** Raw step record for administrators troubleshooting the agent; hidden from normal tester workflows. */
function Diagnostics({ runId, seq }: { runId: string; seq: number }) {
  const [open, setOpen] = useState(false);
  const raw = useQuery({ queryKey: ['raw-run', runId], queryFn: () => fetch(`/api/runs/${runId}`).then((r) => r.json()), enabled: open });
  const s = raw.data?.steps?.find((x: { seq: number }) => x.seq === seq);
  return (
    <details onToggle={(e) => setOpen((e.target as HTMLDetailsElement).open)} style={{ marginTop: 12 }}>
      <summary>Technical details (administrators)</summary>
      {raw.isFetching && <p className="muted">Loading…</p>}
      {s && <pre className="small" style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{JSON.stringify({ action: s.actionType, args: s.actionArgs, outcome: s.outcome, detail: s.outcomeDetail, signals: s.signals }, null, 2)}</pre>}
    </details>
  );
}
