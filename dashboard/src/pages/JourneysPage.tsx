import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, type Journey } from '../api';
import { useAuth } from '../auth';
import { Badge, Empty, ErrorBox, Icon, Loading, PageHead } from '../components';
import { Area, Num, Text } from './PersonasPage';

function blankGoalJourney(): Journey {
  return {
    key: '', version: 0, type: 'goal', name: '', goal: '', description: '', startPath: '/', primary: false, targetApp: null,
    successCriteria: { urlContains: '', textVisible: '' }, milestones: [], essentialData: [], testData: {}, forbiddenNamePatterns: [], maxPages: 15,
  };
}

export function JourneysPage() {
  const { hasRole } = useAuth();
  const qc = useQueryClient();
  const list = useQuery({ queryKey: ['journeys', 'all'], queryFn: () => api.journeys(true) });
  const [editing, setEditing] = useState<{ journey: Journey; isNew: boolean } | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['journeys'] });
  const toggle = useMutation({ mutationFn: ({ key, active }: { key: string; active: boolean }) => api.setJourneyActive(key, active), onSuccess: refresh });
  const dup = useMutation({ mutationFn: api.duplicateJourney, onSuccess: (e) => { refresh(); setEditing({ journey: e.definition, isNew: false }); } });
  const canEdit = hasRole('TESTER');

  return (
    <>
      <PageHead title="Journeys" lead="A journey is a user goal with checkpoints that define success. Scripted journeys are written for one application; goal journeys work on any allowed website with the AI assistant."
        actions={canEdit && <button className="btn btn-primary" onClick={() => setEditing({ journey: blankGoalJourney(), isNew: true })}><Icon name="plus" /> New goal journey</button>} />
      {editing && <JourneyEditor initial={editing.journey} isNew={editing.isNew} onClose={() => setEditing(null)} onSaved={() => { refresh(); setEditing(null); }} />}
      {list.isPending && <Loading />}
      {list.isError && <ErrorBox error={list.error} />}
      {list.data && list.data.length === 0 && <Empty title="No journeys yet" />}
      <div className="grid-cards">
        {list.data?.map(({ definition: j, active, source, versions }) => (
          <article key={j.key} className="panel" style={{ margin: 0, opacity: active ? 1 : 0.75 }}>
            <div className="spread">
              <h2 style={{ margin: 0 }}>{j.name} <span className="muted small">v{j.version}</span></h2>
              <Badge tone={active ? 'ok' : 'neutral'}>{active ? 'Active' : 'Inactive'}</Badge>
            </div>
            <p className="muted small">{j.type === 'goal' ? 'Goal journey (AI-assisted)' : j.type === 'explore' ? 'Explore journey (used by "Explore the site" mode)' : `Scripted journey${j.targetApp ? ` for ${j.targetApp}` : ''}`}{j.primary ? ' · primary' : ''}</p>
            <p>{j.goal}</p>
            {j.type === 'goal' ? (
              <p className="small">Success: {[j.successCriteria?.urlContains && `address contains “${j.successCriteria.urlContains}”`, j.successCriteria?.textVisible && `“${j.successCriteria.textVisible}” is visible`].filter(Boolean).join(' or ')}</p>
            ) : (
              <p className="small">Checkpoints: {j.milestones.map((m) => m.name).join(' → ')}</p>
            )}
            <p className="muted small">{source === 'SEED' ? 'Sample journey' : 'Created by your team'} · {versions} version{versions === 1 ? '' : 's'}</p>
            {canEdit && (
              <div className="row">
                <button className="btn btn-sm" onClick={() => setEditing({ journey: j, isNew: false })}>Edit</button>
                <button className="btn btn-sm" onClick={() => dup.mutate(j.key)} disabled={dup.isPending}>Duplicate</button>
                <button className="btn btn-sm btn-ghost" onClick={() => toggle.mutate({ key: j.key, active: !active })}>{active ? 'Deactivate' : 'Activate'}</button>
              </div>
            )}
          </article>
        ))}
      </div>
      {(toggle.isError || dup.isError) && <ErrorBox error={toggle.error ?? dup.error} />}
    </>
  );
}

function testDataText(d: Record<string, string[]> | undefined) {
  return Object.entries(d ?? {}).map(([k, v]) => `${k} = ${v.join(' | ')}`).join('\n');
}
function parseTestData(s: string): Record<string, string[]> {
  const out: Record<string, string[]> = {};
  for (const line of s.split('\n')) {
    const i = line.indexOf('=');
    if (i > 0) out[line.slice(0, i).trim()] = line.slice(i + 1).split('|').map((x) => x.trim()).filter(Boolean);
  }
  return out;
}

function JourneyEditor({ initial, isNew, onClose, onSaved }: { initial: Journey; isNew: boolean; onClose: () => void; onSaved: () => void }) {
  const [j, setJ] = useState<Journey>(structuredClone(initial));
  const [advanced, setAdvanced] = useState(JSON.stringify(initial, null, 2));
  const [jsonError, setJsonError] = useState<string | null>(null);
  const [useAdvanced, setUseAdvanced] = useState(false);
  const isGoal = j.type === 'goal';
  const save = useMutation({
    mutationFn: () => {
      let body = j;
      if (useAdvanced) {
        body = JSON.parse(advanced) as Journey;
      }
      return api.saveJourney(body, isNew);
    },
    onSuccess: onSaved,
  });
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (useAdvanced) {
      try {
        JSON.parse(advanced);
        setJsonError(null);
      } catch (err) {
        setJsonError(`The advanced definition is not valid JSON: ${(err as Error).message}`);
        return;
      }
    }
    save.mutate();
  };
  return (
    <section className="panel" aria-labelledby="je-h">
      <div className="panel-head">
        <h2 id="je-h">{isNew ? 'New goal journey' : `Edit ${initial.name}`}</h2>
        <button className="btn btn-sm" onClick={onClose}>Close</button>
      </div>
      {!isNew && <p className="small muted">Saving creates a new version. Earlier test runs keep the version they used.</p>}
      <form onSubmit={submit} noValidate>
        {!useAdvanced && (
          <>
            <div className="form-grid">
              <Text label="Name" value={j.name} onChange={(v) => setJ({ ...j, name: v })} required />
              <Text label="Start page" hint="Path on the target, e.g. / or /shop" value={j.startPath} onChange={(v) => setJ({ ...j, startPath: v })} required />
              <Text label="Goal" hint="What the persona tries to achieve" value={j.goal} onChange={(v) => setJ({ ...j, goal: v })} required wide />
              <Text label="Description" value={j.description ?? ''} onChange={(v) => setJ({ ...j, description: v })} wide />
              {!isGoal && <Text label="Written for application" hint="Scripted journeys only run on this app" value={j.targetApp ?? ''} onChange={(v) => setJ({ ...j, targetApp: v || null })} />}
            </div>
            {isGoal && (
              <>
                <h3>Success criteria <span className="hint muted small">(at least one)</span></h3>
                <div className="form-grid">
                  <Text label="Address contains" value={j.successCriteria?.urlContains ?? ''} onChange={(v) => setJ({ ...j, successCriteria: { ...j.successCriteria, urlContains: v } })} />
                  <Text label="Text visible on the page" value={j.successCriteria?.textVisible ?? ''} onChange={(v) => setJ({ ...j, successCriteria: { ...j.successCriteria, textVisible: v } })} />
                  <Num label="Maximum pages" value={Number(j.maxPages ?? 15)} min={1} max={40} onChange={(v) => setJ({ ...j, maxPages: v })} />
                </div>
              </>
            )}
            <h3>Test data and restrictions</h3>
            <div className="form-grid">
              <Area label="Synthetic test data" hint="One per line: key = value | alternative. Never real personal data." value={testDataText(j.testData)}
                onChange={(v) => setJ({ ...j, testData: parseTestData(v) })} />
              <Area label="Never activate controls matching" hint="One pattern per line (regular expression), e.g. (?i)delete" value={(j.forbiddenNamePatterns ?? []).join('\n')}
                onChange={(v) => setJ({ ...j, forbiddenNamePatterns: v.split('\n').map((x) => x.trim()).filter(Boolean) })} />
            </div>
          </>
        )}
        <details open={useAdvanced} onToggle={(e) => { const open = (e.target as HTMLDetailsElement).open; if (open) setAdvanced(JSON.stringify(j, null, 2)); setUseAdvanced(open); }}>
          <summary>Advanced: edit the full definition (checkpoints, intents)</summary>
          <p className="small muted">The server validates the definition before saving. Use this for scripted journeys’ checkpoints and intent hints.</p>
          <textarea rows={18} value={advanced} onChange={(e) => setAdvanced(e.target.value)} style={{ fontFamily: 'Consolas, monospace', fontSize: '.85rem' }}
            aria-invalid={!!jsonError} aria-label="Full journey definition (JSON)" />
          {jsonError && <p className="field-error" role="alert">{jsonError}</p>}
        </details>
        {save.isError && <ErrorBox error={save.error} />}
        <div className="row" style={{ marginTop: 12 }}>
          <button className="btn btn-primary" type="submit" disabled={save.isPending}>{isNew ? 'Create journey' : 'Save new version'}</button>
          <button className="btn" type="button" onClick={onClose}>Cancel</button>
        </div>
      </form>
    </section>
  );
}
