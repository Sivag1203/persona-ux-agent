import { useState } from 'react';
import { Link, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, type FindingDetail } from '../api';
import { Badge, CategoryLabel, ErrorBox, Loading, PageHead, PriorityBadge, ReviewBadge, SeverityBadge, TierBadge } from '../components';
import { EvidenceViewer } from '../EvidenceViewer';
import { JIRA_STATUS, PRIORITY, REVIEW_STATUS, SEVERITY, label } from '../labels';
import { formatDate } from '../format';

export function IssueDetailPage() {
  const { id = '' } = useParams();
  const detail = useQuery({ queryKey: ['finding', id], queryFn: () => api.finding(id) });
  if (detail.isPending) return <Loading />;
  if (detail.isError) return <ErrorBox error={detail.error} />;
  const d = detail.data;
  const f = d.finding;
  return (
    <>
      <PageHead
        crumbs={<><Link to="/issues">Issues</Link>{d.run && <> / <Link to={`/issues?run=${d.run.id}`}>{d.run.name ?? d.run.target ?? 'Test run'}</Link></>} / {f.publicId}</>}
        title={<><span className="muted">{f.publicId}</span> {f.title}</>}
        lead={
          <span className="row">
            <PriorityBadge priority={f.priority} overridden={f.priorityOverridden} />
            <SeverityBadge severity={f.severity} overridden={f.severityOverridden} />
            <ReviewBadge status={f.status} />
            <TierBadge tier={f.evidenceTier} />
            <Badge><CategoryLabel category={f.category} /></Badge>
            {f.wcagRefs.map((w) => (
              <Badge key={w}>WCAG {w}</Badge>
            ))}
            {f.occurrence === 'RECURRING' && <Badge tone="warn">Recurring</Badge>}
          </span>
        }
      />
      {d.previousOccurrence && (
        <p className="notice">
          Also found in an earlier test run as <Link to={`/issues/${d.previousOccurrence.publicId}`}>{d.previousOccurrence.publicId}</Link> (
          {label(REVIEW_STATUS, d.previousOccurrence.status)}). Reviewer severity/priority from that run were carried over.
        </p>
      )}
      {d.duplicateOf && (
        <p className="notice">
          Marked as a duplicate of <Link to={`/issues/${d.duplicateOf.publicId}`}>{d.duplicateOf.publicId}</Link>.
        </p>
      )}
      <div className="grid-2">
        <div>
          <section className="panel" aria-labelledby="sum-h">
            <h2 id="sum-h">What happened</h2>
            <p className="pre">{f.description}</p>
            <h3>Why it matters</h3>
            <p>{f.userImpact}</p>
            <h3>Expected behaviour</h3>
            <p>{f.suggestedFix}</p>
            <p className="muted small">
              Journey: {f.journeyKey} · Page: {f.pageKey ?? '—'} · Personas: {f.personasAffected.join(', ')}
              {d.run?.target ? ` · Target: ${d.run.target}` : ''}
            </p>
            {f.technicalDetails && (
              <details className="tech-details">
                <summary>Technical details</summary>
                <pre>{f.technicalDetails}</pre>
              </details>
            )}
          </section>

          {f.aiExplanation && (
            <section className="panel" aria-labelledby="ai-h">
              <h2 id="ai-h">
                AI explanation <Badge tone="warn">AI suggestion — not a measurement</Badge>
              </h2>
              {f.aiExplanation.userImpact ? <p>{String(f.aiExplanation.userImpact)}</p> : null}
              {f.aiExplanation.explanation ? <p>{String(f.aiExplanation.explanation)}</p> : null}
              {f.aiExplanation.suggestedFix ? <p><strong>AI-suggested expected behaviour:</strong> {String(f.aiExplanation.suggestedFix)}</p> : null}
              <p className="muted small">Based only on the recorded evidence listed below.</p>
            </section>
          )}

          <section className="panel" aria-labelledby="ev-h">
            <h2 id="ev-h">Evidence ({d.evidence.length})</h2>
            {d.evidence.map((v) => {
              const stepLabel = `${v.evidence.personaKey}, step ${v.evidence.stepSeq ?? '—'} on page ${v.evidence.pageKey ?? '—'}`;
              return (
                <div key={v.evidence.observationId} className="evidence-item">
                  <EvidenceViewer annotation={v.annotation} caption={v.explanation} stepLabel={stepLabel} />
                  <div>
                    <p>
                      <strong>{v.explanation ?? v.evidence.summary}</strong>
                    </p>
                    <p className="small muted">
                      {v.evidence.personaKey} · page {v.evidence.pageKey ?? '—'}
                    </p>
                    {v.evidence.stepSeq != null && (
                      <Link className="btn btn-sm" to={`/runs/${v.evidence.runId}?step=${v.evidence.stepSeq}`}>
                        Replay step {v.evidence.stepSeq}
                      </Link>
                    )}
                    <details style={{ marginTop: 8 }}>
                      <summary>Details</summary>
                      <p className="small">{v.evidence.summary}</p>
                    </details>
                  </div>
                </div>
              );
            })}
          </section>

          <details className="panel">
            <summary>How the priority was suggested</summary>
            <dl className="facts small">
              {Object.entries(f.scoreBreakdown).filter(([k]) => k !== 'pages').map(([k, v]) => (
                <div key={k} style={{ display: 'contents' }}>
                  <dt>{k}</dt>
                  <dd>{String(v)}</dd>
                </div>
              ))}
            </dl>
          </details>
        </div>

        <aside>
          <ClassificationPanel detail={d} />
          <ReviewPanel detail={d} />
          <JiraPanel detail={d} />
          <section className="panel" aria-labelledby="hist-h">
            <h2 id="hist-h">History</h2>
            {d.reviews.length === 0 ? (
              <p className="muted">No changes yet.</p>
            ) : (
              <ol className="history">
                {d.reviews.map((r) => (
                  <li key={r.id}>
                    <strong>{r.reviewer}</strong> {describe(r)}
                    <span className="muted small block">{formatDate(r.createdAt)}</span>
                    {r.comment && <span className="block small">“{r.comment}”</span>}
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

function describe(r: FindingDetail['reviews'][number]) {
  if (r.field) return `changed ${r.field} from ${r.oldValue} to ${r.newValue}`;
  if (r.action === 'JIRA_EXPORT') return `Jira: ${r.comment ?? ''}`;
  return `${label(REVIEW_STATUS, r.fromStatus)} → ${label(REVIEW_STATUS, r.toStatus)}`;
}

function useRefresh(id: string) {
  const qc = useQueryClient();
  return (data: FindingDetail) => {
    qc.setQueryData(['finding', id], data);
    qc.invalidateQueries({ queryKey: ['findings'] });
    qc.invalidateQueries({ queryKey: ['overview'] });
  };
}

function ClassificationPanel({ detail }: { detail: FindingDetail }) {
  const { id = '' } = useParams();
  const f = detail.finding;
  const [severity, setSeverity] = useState(f.severity);
  const [priority, setPriority] = useState(f.priority);
  const [reason, setReason] = useState('');
  const refresh = useRefresh(id);
  const save = useMutation({
    mutationFn: () =>
      api.classify(f.id, {
        severity: severity !== f.severity ? severity : undefined,
        priority: priority !== f.priority ? priority : undefined,
        reason: reason.trim() || undefined,
        expectedVersion: f.version,
      }),
    onSuccess: (data) => {
      setReason('');
      refresh(data);
    },
  });
  const changed = severity !== f.severity || priority !== f.priority;
  return (
    <section className="panel" aria-labelledby="cls-h">
      <h2 id="cls-h">Severity and priority</h2>
      <p className="small muted">
        <strong>Severity</strong>: how seriously it affects users. <strong>Priority</strong>: how urgently to fix it.
      </p>
      {detail.canReview ? (
        <form
          onSubmit={(e) => {
            e.preventDefault();
            if (changed) save.mutate();
          }}
        >
          <label className="field">
            <span>Severity <span className="hint">(suggested: {label(SEVERITY, f.suggestedSeverity)})</span></span>
            <select value={severity} onChange={(e) => setSeverity(e.target.value)}>
              {Object.keys(SEVERITY).map((k) => (
                <option key={k} value={k}>
                  {SEVERITY[k].label} — {SEVERITY[k].help}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span>Priority <span className="hint">(suggested: {f.suggestedPriority})</span></span>
            <select value={priority} onChange={(e) => setPriority(e.target.value)}>
              {Object.keys(PRIORITY).map((k) => (
                <option key={k} value={k}>
                  {k} — {PRIORITY[k].help}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            <span>Reason <span className="hint">(optional)</span></span>
            <input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={2000} />
          </label>
          <button className="btn btn-primary" type="submit" disabled={!changed || save.isPending}>
            Save
          </button>
          {save.isError && <ErrorBox error={save.error} />}
          {save.isSuccess && <p role="status" className="small">Saved.</p>}
        </form>
      ) : (
        <p>
          Severity {label(SEVERITY, f.severity)} · Priority {f.priority}. Only reviewers can change these.
        </p>
      )}
      {(f.severityOverridden || f.priorityOverridden) && (
        <p className="small muted">✎ = set by a reviewer (suggested: {label(SEVERITY, f.suggestedSeverity)}, {f.suggestedPriority}).</p>
      )}
    </section>
  );
}

const DECISIONS: Record<string, { decision: string; label: string; primary?: boolean; needsComment?: boolean }[]> = {
  OPEN: [
    { decision: 'ACCEPT', label: 'Accept', primary: true },
    { decision: 'REJECT', label: 'Reject', needsComment: true },
    { decision: 'REQUEST_REVISION', label: 'Request revision', needsComment: true },
  ],
  ACCEPTED: [
    { decision: 'MARK_FIXED', label: 'Mark as fixed', primary: true },
    { decision: 'REOPEN', label: 'Reopen' },
  ],
};
DECISIONS.REOPENED = DECISIONS.OPEN;

function ReviewPanel({ detail }: { detail: FindingDetail }) {
  const { id = '' } = useParams();
  const f = detail.finding;
  const [comment, setComment] = useState('');
  const [error, setError] = useState<string | null>(null);
  const refresh = useRefresh(id);
  const act = useMutation({
    mutationFn: (decision: string) => api.review(f.id, { decision, comment: comment.trim() || undefined, expectedVersion: f.version }),
    onSuccess: (data) => {
      setComment('');
      refresh(data);
    },
  });
  const options = DECISIONS[f.status] ?? [{ decision: 'REOPEN', label: 'Reopen' }];
  return (
    <section className="panel" aria-labelledby="rev-h">
      <h2 id="rev-h">Review</h2>
      <p className="small">
        Status: <ReviewBadge status={f.status} /> <span className="muted">{REVIEW_STATUS[f.status]?.help}</span>
      </p>
      {detail.canReview ? (
        <>
          <label className="field">
            <span>Comment <span className="hint">(required to reject or request a revision)</span></span>
            <textarea rows={3} value={comment} onChange={(e) => setComment(e.target.value)} maxLength={2000} aria-invalid={!!error} />
          </label>
          <div className="row">
            {options.map((o) => (
              <button key={o.decision} type="button" className={`btn ${o.primary ? 'btn-primary' : ''}`} disabled={act.isPending}
                onClick={() => {
                  if (o.needsComment && !comment.trim()) {
                    setError(o.decision === 'REJECT' ? 'Give a reason for rejecting this issue.' : 'Describe what should be revised.');
                    return;
                  }
                  setError(null);
                  act.mutate(o.decision);
                }}>
                {o.label}
              </button>
            ))}
          </div>
          {error && <p className="field-error" role="alert">{error}</p>}
          {act.isError && <ErrorBox error={act.error} />}
        </>
      ) : (
        <p className="muted small">Only reviewers can change the review status.</p>
      )}
    </section>
  );
}

function JiraPanel({ detail }: { detail: FindingDetail }) {
  const { id = '' } = useParams();
  const f = detail.finding;
  const refresh = useRefresh(id);
  const exp = useMutation({ mutationFn: (action: string) => api.exportToJira(f.id, action), onSuccess: refresh });
  const jira = detail.jira;
  const state = jira?.state ?? 'NOT_EXPORTED';
  if (!detail.jiraConfigured) {
    return (
      <section className="panel" aria-labelledby="jira-h">
        <h2 id="jira-h">Jira</h2>
        <p className="muted small">Jira export is not configured. An administrator can set it up (see Administration).</p>
      </section>
    );
  }
  const eligible = ['ACCEPTED', 'FIXED'].includes(f.status);
  return (
    <section className="panel" aria-labelledby="jira-h">
      <h2 id="jira-h">Jira</h2>
      <p>
        <Badge tone={state === 'LINKED' || state === 'REUSED' ? 'ok' : state === 'FAILED' || state === 'INVALID_LINK' ? 'bad' : state === 'NEEDS_RECONCILIATION' ? 'warn' : 'neutral'}>
          {JIRA_STATUS[state] ?? state}
        </Badge>{' '}
        {jira?.issueKey && jira.issueUrl && (
          <a href={jira.issueUrl} target="_blank" rel="noreferrer">
            {jira.issueKey}
          </a>
        )}
      </p>
      {jira?.message && <p className="small">{jira.message}</p>}
      {detail.canReview && !jira?.issueKey && (
        <>
          <button className="btn btn-primary" disabled={!eligible || exp.isPending} onClick={() => exp.mutate('EXPORT')}>
            {state === 'NEEDS_RECONCILIATION' || state === 'FAILED' ? 'Check Jira and export' : 'Export to Jira'}
          </button>
          {!eligible && <p className="small muted">Accept the issue first; only accepted issues are exported.</p>}
        </>
      )}
      {detail.canReview && state === 'INVALID_LINK' && (
        <button className="btn" disabled={exp.isPending} onClick={() => exp.mutate('RELINK')}>
          Search Jira and relink
        </button>
      )}
      {exp.isError && <ErrorBox error={exp.error} />}
      <p className="small muted">Exporting again reuses the linked Jira issue; it never creates a second one for the same issue.</p>
    </section>
  );
}
