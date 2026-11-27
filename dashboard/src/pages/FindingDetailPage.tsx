import { Link, useParams } from 'react-router';
import { useQuery } from '@tanstack/react-query';
import { api, artifactUrl } from '../api';
import { Badge, ErrorBox, Loading, SeverityBadge, StatusBadge, TierBadge } from '../components';
import { formatDate } from '../format';
import { ReviewPanel } from './ReviewPanel';

export function FindingDetailPage() {
  const { id = '' } = useParams();
  const detail = useQuery({ queryKey: ['finding', id], queryFn: () => api.finding(Number(id)) });

  if (detail.isPending) return <Loading />;
  if (detail.isError) return <ErrorBox error={detail.error} />;
  const { finding: f, evidence, reviews, duplicateOf } = detail.data;
  const breakdown = f.scoreBreakdown as Record<string, unknown>;
  const ai = f.aiExplanation as Record<string, unknown> | null;

  return (
    <>
      <p className="crumbs">
        <Link to="/">Overview</Link> / <Link to={`/evaluations/${f.evaluationId}`}>Evaluation</Link> /{' '}
        <Link to={`/evaluations/${f.evaluationId}/findings`}>Findings</Link> / {f.publicId}
      </p>
      <h1>
        {f.publicId}: {f.title}
      </h1>
      <p className="badges">
        <SeverityBadge severity={f.severity} /> <TierBadge tier={f.evidenceTier} confidence={f.confidence} /> <StatusBadge status={f.status} />
        <Badge kind="neutral">{f.category.toLowerCase()}</Badge> <Badge kind="neutral">{f.ruleId}</Badge>
        {f.wcagRefs.map((w) => (
          <Badge key={w} kind="neutral">
            WCAG {w}
          </Badge>
        ))}
      </p>
      {duplicateOf && (
        <p>
          Marked as duplicate of <Link to={`/findings/${duplicateOf.id}`}>{duplicateOf.publicId}</Link>.
        </p>
      )}

      <div className="two-col">
        <div>
          <section className="panel">
            <h2>What was observed</h2>
            <p className="pre">{f.description}</p>
            <h2>Why it matters</h2>
            <p>{f.userImpact}</p>
            <h2>Suggested fix</h2>
            <p>{f.suggestedFix}</p>
            <p className="muted small">
              Text source: {f.textSource === 'TEMPLATE' ? 'rule template (deterministic)' : f.textSource === 'REVIEWER' ? 'edited by reviewer' : f.textSource} ·
              revision {f.revision} · journey {f.journeyKey} · personas {f.personasAffected.join(', ')}
            </p>
          </section>

          {ai && (
            <section className="panel ai-panel" aria-labelledby="ai-h">
              <h2 id="ai-h">
                AI explanation <Badge kind="tier-AI">AI inference — not measured</Badge>
              </h2>
              {ai.userImpact ? <p><strong>Impact for this persona:</strong> {String(ai.userImpact)}</p> : null}
              {ai.explanation ? <p>{String(ai.explanation)}</p> : null}
              {ai.suggestedFix ? <p><strong>AI-suggested fix:</strong> {String(ai.suggestedFix)}</p> : null}
              <p className="muted small">
                Model {String(ai.model ?? '?')} · cites observations {Array.isArray(ai.citedObservationIds) ? (ai.citedObservationIds as unknown[]).join(', ') : '—'} (all
                verified to exist).
              </p>
            </section>
          )}

          <section className="panel" aria-labelledby="ev-h">
            <h2 id="ev-h">Evidence ({evidence.length})</h2>
            <ul className="evidence">
              {evidence.map((e) => (
                <li key={e.observationId}>
                  {e.screenshotArtifactId && (
                    <Link to={`/runs/${e.runId}?step=${e.stepSeq ?? ''}`} className="thumb" aria-label={`Open replay at step ${e.stepSeq} for ${e.personaKey}`}>
                      <img src={artifactUrl(e.screenshotArtifactId)} alt="" loading="lazy" />
                    </Link>
                  )}
                  <div>
                    <p>
                      <TierBadge tier={e.tier} /> <code>{e.type}</code> · <strong>{e.personaKey}</strong> · page {e.pageKey} · step {e.stepSeq ?? '—'} · observation #
                      {e.observationId}
                    </p>
                    <p>{e.summary}</p>
                    <p className="small">
                      <Link to={`/runs/${e.runId}?step=${e.stepSeq ?? ''}`}>Open in replay</Link>
                      {e.artifactId && (
                        <>
                          {' · '}
                          <a href={artifactUrl(e.artifactId)} target="_blank" rel="noreferrer">
                            raw scanner/trace data
                          </a>
                        </>
                      )}
                    </p>
                  </div>
                </li>
              ))}
            </ul>
          </section>
        </div>

        <aside>
          <ReviewPanel finding={f} />
          <section className="panel" aria-labelledby="score-h">
            <h2 id="score-h">Why this priority ({f.priorityScore.toFixed(1)})</h2>
            <dl className="facts small">
              {Object.entries(breakdown)
                .filter(([k]) => k !== 'pages')
                .map(([k, v]) => (
                  <div key={k} className="fact-row">
                    <dt>{k}</dt>
                    <dd>{String(v)}</dd>
                  </div>
                ))}
            </dl>
          </section>
          <section className="panel" aria-labelledby="hist-h">
            <h2 id="hist-h">Review history</h2>
            {reviews.length === 0 ? (
              <p className="muted">No decisions yet.</p>
            ) : (
              <ol className="history">
                {reviews.map((r) => (
                  <li key={r.id}>
                    <strong>{r.reviewer}</strong> {r.action.replace('_', ' ').toLowerCase()} ({r.fromStatus} → {r.toStatus})
                    <span className="muted block small">{formatDate(r.createdAt)}</span>
                    {r.comment && <span className="block">“{r.comment}”</span>}
                  </li>
                ))}
              </ol>
            )}
          </section>
        </aside>
      </div>
    </>
  );
}
