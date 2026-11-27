import { useEffect, useMemo, useState } from 'react';
import { Link, useParams, useSearchParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api, artifactUrl, TERMINAL_RUN, type Step } from '../api';
import { Badge, ErrorBox, Loading, SourceBadge, StatusBadge, TierBadge } from '../components';

type Box = { x: number; y: number; w: number; h: number };

export function RunReplayPage() {
  const { id = '' } = useParams();
  const [params, setParams] = useSearchParams();
  const run = useQuery({
    queryKey: ['run', id],
    queryFn: () => api.run(id),
    refetchInterval: (q) => (q.state.data && TERMINAL_RUN.includes(q.state.data.run.status) ? false : 2000),
  });
  const steps = run.data?.steps ?? [];
  const requested = Number(params.get('step'));
  const [index, setIndex] = useState(0);

  useEffect(() => {
    if (!steps.length) return;
    const fromUrl = steps.findIndex((s) => s.seq === requested);
    setIndex(fromUrl >= 0 ? fromUrl : 0);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [run.data?.run.id, requested, steps.length]);

  const step: Step | undefined = steps[Math.min(index, steps.length - 1)];
  const observations = useMemo(() => (run.data?.observations ?? []).filter((o) => o.stepSeq === step?.seq), [run.data, step]);

  const go = (i: number) => {
    const next = Math.max(0, Math.min(steps.length - 1, i));
    setIndex(next);
    setParams({ step: String(steps[next].seq) }, { replace: true });
  };

  useEffect(() => {
    const onKey = (ev: KeyboardEvent) => {
      const tag = (ev.target as HTMLElement)?.tagName;
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
      if (ev.key === 'ArrowRight') go(index + 1);
      if (ev.key === 'ArrowLeft') go(index - 1);
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  });

  if (run.isPending) return <Loading />;
  if (run.isError) return <ErrorBox error={run.error} />;
  const { run: r, persona } = run.data;
  const signals = (step?.signals ?? {}) as Record<string, unknown>;
  const box = signals.targetBox as Box | undefined;
  const viewport = signals.viewport as { width: number; height: number } | undefined;
  const trace = (signals.keyboardTrace as Array<Record<string, unknown>> | undefined) ?? [];
  const newText = (signals.newText as string[] | undefined) ?? [];

  return (
    <>
      <p className="crumbs">
        <Link to="/">Overview</Link> / <Link to={`/evaluations/${r.evaluationId}`}>Evaluation</Link> / Run replay
      </p>
      <div className="page-head">
        <div>
          <h1>
            {persona.name} — {r.journeyKey} <StatusBadge status={r.status} />
          </h1>
          <p className="muted">
            {persona.title} · {persona.browser.zoomDescription} · {persona.input.keyboardOnly ? 'keyboard only' : 'mouse and keyboard'} · locale{' '}
            {persona.browser.locale} · mode {run.data.evaluationMode}
          </p>
          {r.outcomeDetail && <p>{r.outcomeDetail}</p>}
        </div>
      </div>

      {steps.length === 0 ? (
        <p className="muted">No steps recorded yet.</p>
      ) : (
        <div className="replay">
          <nav aria-label="Steps" className="timeline">
            <ol>
              {steps.map((s, i) => (
                <li key={s.id}>
                  <button className={`step-btn ${i === index ? 'current' : ''} outcome-${s.outcome}`} onClick={() => go(i)} aria-current={i === index ? 'step' : undefined}>
                    <span className="seq">{s.seq}</span>
                    <span className="step-label">
                      <strong>{s.actionType}</strong> {String(s.actionArgs.target ?? s.actionArgs.key ?? '')}
                      <span className="muted block small">
                        {s.pageKey} · {s.outcome}
                        {s.decisionSource === 'AI' ? ' · AI' : s.decisionSource === 'SCRIPTED_FALLBACK' ? ' · fallback' : ''}
                      </span>
                    </span>
                  </button>
                </li>
              ))}
            </ol>
          </nav>

          {step && (
            <section className="step-detail" aria-labelledby="step-h">
              <div className="step-toolbar">
                <button className="btn btn-small" onClick={() => go(index - 1)} disabled={index === 0}>
                  ← Previous
                </button>
                <h2 id="step-h" className="h3">
                  Step {step.seq} of {steps[steps.length - 1].seq}: {step.actionType}
                </h2>
                <button className="btn btn-small" onClick={() => go(index + 1)} disabled={index === steps.length - 1}>
                  Next →
                </button>
              </div>
              <div className="shot">
                {step.screenshotArtifactId ? (
                  <div className="shot-frame">
                    <img
                      src={artifactUrl(step.screenshotArtifactId)}
                      alt={`Screenshot of page '${step.pageKey}' before step ${step.seq}`}
                    />
                    {box && viewport && (
                      <div
                        className="target-box"
                        aria-hidden="true"
                        style={{
                          left: `${(box.x / viewport.width) * 100}%`,
                          top: `${(box.y / viewport.height) * 100}%`,
                          width: `${(box.w / viewport.width) * 100}%`,
                          height: `${(box.h / viewport.height) * 100}%`,
                        }}
                      />
                    )}
                  </div>
                ) : (
                  <p className="muted">No screenshot for this step.</p>
                )}
                <p className="muted small">Screenshot taken before the action; the outline marks the target element.</p>
              </div>

              <dl className="facts">
                <dt>Page</dt>
                <dd>
                  {step.pageKey} <span className="muted small">{step.url}</span>
                </dd>
                <dt>Action</dt>
                <dd>
                  <code>{step.actionType}</code> {Object.entries(step.actionArgs).filter(([k]) => !['intent'].includes(k)).map(([k, v]) => `${k}=${typeof v === 'string' ? v : JSON.stringify(v)}`).join(' · ')}
                </dd>
                <dt>Chosen by</dt>
                <dd>
                  <SourceBadge source={step.decisionSource} />
                  {(signals.decision as Record<string, unknown> | undefined)?.sourceNote ? (
                    <span className="muted small"> {String((signals.decision as Record<string, unknown>).sourceNote)}</span>
                  ) : null}
                </dd>
                <dt>Rationale</dt>
                <dd>
                  {step.rationale ?? '—'}{' '}
                  {step.rationaleSource && <Badge kind={step.rationaleSource === 'AI' ? 'tier-AI' : 'neutral'}>{step.rationaleSource === 'AI' ? 'AI-written' : 'Template text'}</Badge>}
                </dd>
                <dt>Outcome</dt>
                <dd>
                  <StatusBadge status={step.outcome} /> {step.outcomeDetail} <span className="muted small">({step.durationMs} ms)</span>
                </dd>
                <dt>Feedback</dt>
                <dd>
                  {signals.feedback === true
                    ? `Yes (${String(signals.feedbackKind)}${signals.feedbackLatencyMs ? `, after ${String(signals.feedbackLatencyMs)} ms` : ''})`
                    : signals.feedback === false
                      ? 'None detected'
                      : '—'}
                  {newText.length > 0 && (
                    <ul className="small">
                      {newText.map((t) => (
                        <li key={t}>“{t}”</li>
                      ))}
                    </ul>
                  )}
                </dd>
              </dl>

              {trace.length > 0 && (
                <details open>
                  <summary>Keyboard trace ({trace.length} Tab presses)</summary>
                  <ol className="small trace">
                    {trace.map((t, i) => (
                      <li key={i}>
                        {String(t.tag)} {t.name ? `“${String(t.name)}”` : '(no name)'} {t.isTarget ? <strong>← target</strong> : null}
                      </li>
                    ))}
                  </ol>
                </details>
              )}

              {observations.length > 0 && (
                <section aria-labelledby="obs-h">
                  <h3 id="obs-h">Evidence recorded at this step</h3>
                  <ul className="obs-list">
                    {observations.map((o) => (
                      <li key={o.id}>
                        <TierBadge tier={o.tier} /> <code>{o.type}</code> {o.summary}
                        {o.artifactId && (
                          <>
                            {' '}
                            <a href={artifactUrl(o.artifactId)} target="_blank" rel="noreferrer">
                              raw data
                            </a>
                          </>
                        )}
                      </li>
                    ))}
                  </ul>
                </section>
              )}
            </section>
          )}
        </div>
      )}
    </>
  );
}
