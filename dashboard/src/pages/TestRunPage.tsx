import { Link, useNavigate, useParams } from 'react-router';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, isEvaluationActive, reportUrl } from '../api';
import { useAuth } from '../auth';
import { ErrorBox, Icon, Loading, Menu, PageHead, Progress, RunBadge } from '../components';
import { MODE } from '../labels';
import { duration, formatDate, percent } from '../format';

export function ExportMenu({ evaluationId }: { evaluationId: string }) {
  return (
    <Menu label="Export report" icon="download">
      <a href={reportUrl(evaluationId, 'pdf')} download>
        PDF report
      </a>
      <a href={reportUrl(evaluationId, 'xlsx')} download>
        Excel workbook (.xlsx)
      </a>
      <a href={reportUrl(evaluationId, 'html')} download>
        Web page (.html)
      </a>
    </Menu>
  );
}

export function TestRunPage() {
  const { id = '' } = useParams();
  const qc = useQueryClient();
  const navigate = useNavigate();
  const { hasRole } = useAuth();
  const evaluation = useQuery({
    queryKey: ['evaluation', id],
    queryFn: () => api.evaluation(id),
    refetchInterval: (q) => (q.state.data && !isEvaluationActive(q.state.data) ? false : 2000),
  });
  const personas = useQuery({ queryKey: ['personas', 'all'], queryFn: () => api.personas(true) });
  const cancel = useMutation({ mutationFn: () => api.cancelEvaluation(id), onSuccess: () => qc.invalidateQueries({ queryKey: ['evaluation', id] }) });
  const rerun = useMutation({ mutationFn: () => api.rerun(id), onSuccess: (e) => navigate(`/test-runs/${e.id}`) });

  if (evaluation.isPending) return <Loading />;
  if (evaluation.isError) return <ErrorBox error={evaluation.error} />;
  const e = evaluation.data;
  const active = isEvaluationActive(e);
  const issues = Object.values(e.findingCounts).reduce((a, b) => a + b, 0);
  const personaName = (key: string) => personas.data?.find((p) => p.definition.key === key)?.definition.name ?? key;

  return (
    <>
      <PageHead
        crumbs={<><Link to="/test-runs">Test runs</Link> / Test run</>}
        title={<>{e.name ?? (e.target ? `${e.target.appName} — ${e.target.versionLabel}` : 'UX test run')} <RunBadge status={e.status} /></>}
        lead={
          <>
            {e.target && <>Target: {e.target.appName} — {e.target.versionLabel} ({e.target.baseUrl}) · </>}
            {MODE[e.mode] ?? e.mode} · started {formatDate(e.startedAt ?? e.createdAt)} · {duration(e.startedAt, e.finishedAt)}
          </>
        }
        actions={
          <>
            {active && !e.cancelRequested && hasRole('TESTER') && (
              <button className="btn" onClick={() => cancel.mutate()} disabled={cancel.isPending}>
                Cancel run
              </button>
            )}
            {!active && hasRole('TESTER') && (
              <button className="btn" onClick={() => rerun.mutate()} disabled={rerun.isPending}>
                <Icon name="refresh" /> Run again
              </button>
            )}
            {e.findingsStatus === 'READY' && (
              <>
                <Link className="btn btn-primary" to={`/issues?run=${e.id}`}>
                  Review {issues} issue{issues === 1 ? '' : 's'}
                </Link>
                <ExportMenu evaluationId={e.id} />
              </>
            )}
          </>
        }
      />
      {rerun.isError && <ErrorBox error={rerun.error} />}
      <p role="status" className="notice">
        {active
          ? e.status === 'ANALYZING'
            ? 'All personas have finished. Turning the evidence into issues…'
            : `${e.runs.filter((r) => r.status === 'RUNNING').length} persona(s) running, ${e.runs.filter((r) => r.status === 'QUEUED').length} queued.`
          : `${e.runs.filter((r) => r.status === 'SUCCEEDED').length} of ${e.runs.length} persona runs completed their journey.`}
      </p>
      <div className="grid-cards">
        {e.runs.map((r) => (
          <article key={r.id} className="panel" style={{ margin: 0 }}>
            <div className="spread">
              <h2 style={{ margin: 0 }}>{personaName(r.personaKey)}</h2>
              <RunBadge status={r.status} />
            </div>
            <p className="muted small">Journey: {r.journeyKey}</p>
            <Progress value={percent(r.highestMilestone, r.milestonesTotal)} label={`Checkpoints reached: ${r.highestMilestone} of ${r.milestonesTotal}`} />
            <p className="small">
              Checkpoints {r.highestMilestone}/{r.milestonesTotal} · {r.stepCount} steps · {duration(r.startedAt, r.finishedAt)}
            </p>
            {r.outcomeDetail && <p className="small">{r.outcomeDetail}</p>}
            {e.mode === 'ai-guided' && r.aiFallbacks > 0 && (
              <p className="small muted">{r.aiFallbacks} step(s) used scripted rules because the AI assistant was unavailable.</p>
            )}
            {r.stepCount > 0 && (
              <Link className="btn btn-sm" to={`/runs/${r.id}`}>
                <Icon name="play" /> Replay steps
              </Link>
            )}
          </article>
        ))}
      </div>
    </>
  );
}
