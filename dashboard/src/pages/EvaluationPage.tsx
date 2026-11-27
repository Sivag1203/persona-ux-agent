import { Link, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, isEvaluationActive, reportUrl } from '../api';
import { ErrorBox, Loading, Progress, StatusBadge } from '../components';
import { duration, formatDate, percent, personaName } from '../format';

export function EvaluationPage() {
  const { id = '' } = useParams();
  const qc = useQueryClient();
  const evaluation = useQuery({
    queryKey: ['evaluation', id],
    queryFn: () => api.evaluation(id),
    refetchInterval: (q) => (q.state.data && !isEvaluationActive(q.state.data) ? false : 2000),
  });
  const personas = useQuery({ queryKey: ['personas'], queryFn: api.personas });
  const cancel = useMutation({ mutationFn: () => api.cancelEvaluation(id), onSuccess: () => qc.invalidateQueries({ queryKey: ['evaluation', id] }) });

  if (evaluation.isPending) return <Loading />;
  if (evaluation.isError) return <ErrorBox error={evaluation.error} />;
  const e = evaluation.data;
  const active = isEvaluationActive(e);
  const succeeded = e.runs.filter((r) => r.status === 'SUCCEEDED').length;
  const totalFindings = Object.values(e.findingCounts).reduce((a, b) => a + b, 0);

  return (
    <>
      <div className="page-head">
        <div>
          <p className="crumbs">
            <Link to="/">Overview</Link> / Evaluation
          </p>
          <h1>
            {e.target ? `${e.target.appName} — ${e.target.versionLabel}` : 'Evaluation'} <StatusBadge status={e.status} />
          </h1>
          <p className="muted">
            {e.journeyKeys.join(', ')} · mode <strong>{e.mode === 'ai-guided' ? 'AI-guided (Gemini)' : 'Scripted (no AI)'}</strong> · started{' '}
            {formatDate(e.startedAt ?? e.createdAt)} · duration {duration(e.startedAt, e.finishedAt)}
          </p>
        </div>
        <div className="actions">
          {active && !e.cancelRequested && (
            <button className="btn" onClick={() => cancel.mutate()} disabled={cancel.isPending}>
              Cancel evaluation
            </button>
          )}
          {e.findingsStatus === 'READY' && (
            <>
              <Link className="btn btn-primary" to={`/evaluations/${e.id}/findings`}>
                Review {totalFindings} findings
              </Link>
              <a className="btn" href={reportUrl(e.id, 'html')}>
                Download HTML report
              </a>
            </>
          )}
        </div>
      </div>

      <p role="status" className="summary-line">
        {active
          ? e.status === 'ANALYZING'
            ? 'All runs finished; analysing evidence into findings…'
            : `Running: ${e.runs.filter((r) => r.status === 'RUNNING').length} in progress, ${e.runs.filter((r) => r.status === 'QUEUED').length} queued.`
          : `${succeeded} of ${e.runs.length} runs completed the journey. Findings: ${e.findingsStatus}${e.findingsMessage ? ` — ${e.findingsMessage}` : ''}.`}
      </p>

      <ul className="run-grid">
        {e.runs.map((r) => (
          <li key={r.id} className="card">
            <div className="card-head">
              <h2 className="h3">{personaName(r.personaKey, personas.data)}</h2>
              <StatusBadge status={r.status} />
            </div>
            <p className="muted small">Journey: {r.journeyKey}</p>
            <Progress value={percent(r.highestMilestone, r.milestonesTotal)} label={`Milestones reached: ${r.highestMilestone} of ${r.milestonesTotal}`} />
            <p className="small">
              Milestones {r.highestMilestone}/{r.milestonesTotal} · {r.stepCount} steps · {duration(r.startedAt, r.finishedAt)}
            </p>
            {e.mode === 'ai-guided' && (
              <p className="small">
                AI calls: {r.llmCalls}
                {r.aiFallbacks > 0 ? ` · ${r.aiFallbacks} scripted fallback${r.aiFallbacks === 1 ? '' : 's'}` : ''}
              </p>
            )}
            {r.outcomeDetail && <p className="small">{r.outcomeDetail}</p>}
            {r.errorMessage && r.status === 'ERROR' && <p className="small field-error">{r.errorMessage}</p>}
            {r.stepCount > 0 && (
              <Link className="btn btn-small" to={`/runs/${r.id}`}>
                {active && r.status === 'RUNNING' ? 'Watch steps' : 'Replay steps'}
              </Link>
            )}
          </li>
        ))}
      </ul>
    </>
  );
}
