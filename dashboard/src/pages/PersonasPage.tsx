import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, type Persona } from '../api';
import { useAuth } from '../auth';
import { Badge, Empty, ErrorBox, Icon, Loading, PageHead } from '../components';

const SCREENS: Record<string, [number, number]> = { 'Laptop 1366×768': [1366, 768], 'Desktop 1440×900': [1440, 900], 'Large 1920×1080': [1920, 1080], 'Small laptop 1280×800': [1280, 800] };

export function blankPersona(): Persona {
  return {
    key: '', version: 0, name: '', title: '', summary: '', goal: '', context: '',
    browser: { viewportWidth: 1366, viewportHeight: 768, deviceScaleFactor: 1, reducedMotion: 'no-preference', forcedColors: 'none', colorScheme: 'light', locale: 'en-GB', zoomDescription: '100%' },
    input: { keyboardOnly: false },
    behaviour: { stepBudget: 40, maxRetriesPerElement: 2, feedbackWaitMs: 2000, maxTabPresses: 40, retryOnNoFeedback: false, fillsOptionalFields: false,
      submitWithEnter: false, requiresTotalBeforeCommit: false, languageLens: false, ambiguityStrategy: 'best-match', abandonAfterValidationErrors: 4, abandonAfterUnnecessaryFields: 0 },
    traits: [], likelyFailures: [], frictionSignals: [], simulationLimits: [],
  };
}

export function PersonasPage() {
  const { hasRole } = useAuth();
  const qc = useQueryClient();
  const list = useQuery({ queryKey: ['personas', 'all'], queryFn: () => api.personas(true) });
  const [editing, setEditing] = useState<{ persona: Persona; isNew: boolean } | null>(null);
  const refresh = () => qc.invalidateQueries({ queryKey: ['personas'] });
  const toggle = useMutation({ mutationFn: ({ key, active }: { key: string; active: boolean }) => api.setPersonaActive(key, active), onSuccess: refresh });
  const dup = useMutation({ mutationFn: api.duplicatePersona, onSuccess: (e) => { refresh(); setEditing({ persona: e.definition, isNew: false }); } });
  const canEdit = hasRole('TESTER');

  return (
    <>
      <PageHead title="Personas" lead="A persona is a set of browser conditions, input limits and behaviour rules the agent enforces. It is not a real person and does not prove how real users behave."
        actions={canEdit && <button className="btn btn-primary" onClick={() => setEditing({ persona: blankPersona(), isNew: true })}><Icon name="plus" /> New persona</button>} />
      {editing && <PersonaEditor initial={editing.persona} isNew={editing.isNew} onClose={() => setEditing(null)} onSaved={() => { refresh(); setEditing(null); }} />}
      {list.isPending && <Loading />}
      {list.isError && <ErrorBox error={list.error} />}
      {list.data && list.data.length === 0 && <Empty title="No personas yet" />}
      <div className="grid-cards">
        {list.data?.map(({ definition: p, active, source, versions }) => (
          <article key={p.key} className="panel" style={{ margin: 0, opacity: active ? 1 : 0.75 }}>
            <div className="spread">
              <h2 style={{ margin: 0 }}>{p.name} <span className="muted small">v{p.version}</span></h2>
              <Badge tone={active ? 'ok' : 'neutral'}>{active ? 'Active' : 'Inactive'}</Badge>
            </div>
            <p className="muted small">{p.title}</p>
            <p>{p.summary}</p>
            <p className="small">
              {p.browser.zoomDescription} zoom · {p.input.keyboardOnly ? 'keyboard only' : 'mouse and keyboard'} · up to {p.behaviour.stepBudget} steps
              {p.behaviour.languageLens ? ' · plain-language checks' : ''}
            </p>
            <p className="muted small">{source === 'SEED' ? 'Sample persona' : 'Created by your team'} · {versions} version{versions === 1 ? '' : 's'}</p>
            {canEdit && (
              <div className="row">
                <button className="btn btn-sm" onClick={() => setEditing({ persona: p, isNew: false })}>Edit</button>
                <button className="btn btn-sm" onClick={() => dup.mutate(p.key)} disabled={dup.isPending}>Duplicate</button>
                <button className="btn btn-sm btn-ghost" onClick={() => toggle.mutate({ key: p.key, active: !active })}>{active ? 'Deactivate' : 'Activate'}</button>
              </div>
            )}
          </article>
        ))}
      </div>
      {(toggle.isError || dup.isError) && <ErrorBox error={toggle.error ?? dup.error} />}
    </>
  );
}

function lines(v: string[]) {
  return v.join('\n');
}
function toLines(s: string) {
  return s.split('\n').map((x) => x.trim()).filter(Boolean);
}

function PersonaEditor({ initial, isNew, onClose, onSaved }: { initial: Persona; isNew: boolean; onClose: () => void; onSaved: () => void }) {
  const [p, setP] = useState<Persona>(structuredClone(initial));
  const zoom = Math.round(p.browser.deviceScaleFactor * 100);
  const screen = Object.entries(SCREENS).find(([, [w, h]]) => Math.round(w / p.browser.deviceScaleFactor) === p.browser.viewportWidth && Math.round(h / p.browser.deviceScaleFactor) === p.browser.viewportHeight)?.[0] ?? 'Custom';
  const save = useMutation({ mutationFn: () => api.savePersona(p, isNew), onSuccess: onSaved });
  const setB = (patch: Partial<Persona['behaviour']>) => setP({ ...p, behaviour: { ...p.behaviour, ...patch } });
  const setScreen = (name: string, z: number) => {
    const [w, h] = SCREENS[name] ?? [p.browser.viewportWidth * p.browser.deviceScaleFactor, p.browser.viewportHeight * p.browser.deviceScaleFactor];
    const f = z / 100;
    setP({ ...p, browser: { ...p.browser, viewportWidth: Math.round(w / f), viewportHeight: Math.round(h / f), deviceScaleFactor: f, zoomDescription: `${z}%` } });
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    save.mutate();
  };
  return (
    <section className="panel" aria-labelledby="pe-h">
      <div className="panel-head">
        <h2 id="pe-h">{isNew ? 'New persona' : `Edit ${initial.name}`}</h2>
        <button className="btn btn-sm" onClick={onClose}>Close</button>
      </div>
      {!isNew && <p className="small muted">Saving creates a new version. Earlier test runs keep the version they used.</p>}
      <form onSubmit={submit} noValidate>
        <div className="form-grid">
          <Text label="Name" value={p.name} onChange={(v) => setP({ ...p, name: v })} required />
          <Text label="Short title" value={p.title} onChange={(v) => setP({ ...p, title: v })} />
          <Text label="Summary" value={p.summary} onChange={(v) => setP({ ...p, summary: v })} wide />
          <Text label="User goal" value={p.goal} onChange={(v) => setP({ ...p, goal: v })} required wide />
          <Text label="Context" hint="Device and situation, used by the AI assistant" value={p.context} onChange={(v) => setP({ ...p, context: v })} wide />
        </div>
        <h3>Browser and accessibility needs</h3>
        <div className="form-grid">
          <label className="field">
            <span>Screen</span>
            <select value={screen} onChange={(e) => setScreen(e.target.value, zoom)}>
              {Object.keys(SCREENS).map((s) => <option key={s}>{s}</option>)}
              {screen === 'Custom' && <option>Custom</option>}
            </select>
          </label>
          <label className="field">
            <span>Browser zoom <span className="hint">200% = content twice as large</span></span>
            <select value={zoom} onChange={(e) => setScreen(screen, Number(e.target.value))}>
              {[100, 125, 150, 200].map((z) => <option key={z} value={z}>{z}%</option>)}
            </select>
          </label>
          <Check label="Keyboard only" hint="Pointer actions are refused; uses Tab, Enter and Space" checked={p.input.keyboardOnly} onChange={(v) => setP({ ...p, input: { keyboardOnly: v } })} />
          <Check label="Prefers reduced motion" checked={p.browser.reducedMotion === 'reduce'} onChange={(v) => setP({ ...p, browser: { ...p.browser, reducedMotion: v ? 'reduce' : 'no-preference' } })} />
          <Check label="Plain-language checks" hint="Flags idioms, abbreviations and long sentences" checked={p.behaviour.languageLens} onChange={(v) => setB({ languageLens: v })} />
          <Text label="Browser language" hint="e.g. en-GB, es-ES" value={p.browser.locale} onChange={(v) => setP({ ...p, browser: { ...p.browser, locale: v } })} />
        </div>
        <h3>Patience and behaviour</h3>
        <div className="form-grid">
          <Num label="Maximum steps" hint="Stops (journey not completed) after this many actions" value={p.behaviour.stepBudget} min={5} max={150} onChange={(v) => setB({ stepBudget: v })} />
          <Num label="Retries on a failing control" value={p.behaviour.maxRetriesPerElement} min={0} max={5} onChange={(v) => setB({ maxRetriesPerElement: v })} />
          <Num label="Waits for feedback (ms)" hint="How long a click may take to show a response" value={p.behaviour.feedbackWaitMs} min={200} max={10000} onChange={(v) => setB({ feedbackWaitMs: v })} />
          <Num label="Tab presses before giving up" value={p.behaviour.maxTabPresses} min={0} max={120} onChange={(v) => setB({ maxTabPresses: v })} />
          <Num label="Gives up after validation errors" hint="0 = never" value={p.behaviour.abandonAfterValidationErrors} min={0} max={10} onChange={(v) => setB({ abandonAfterValidationErrors: v })} />
          <Num label="Gives up after unnecessary required fields" hint="0 = never" value={p.behaviour.abandonAfterUnnecessaryFields} min={0} max={10} onChange={(v) => setB({ abandonAfterUnnecessaryFields: v })} />
          <label className="field">
            <span>When labels are unclear</span>
            <select value={p.behaviour.ambiguityStrategy} onChange={(e) => setB({ ambiguityStrategy: e.target.value })}>
              <option value="first-on-page">Picks the first option in reading order</option>
              <option value="best-match">Picks the most specific option</option>
            </select>
          </label>
          <Check label="Clicks again when nothing seems to happen" checked={p.behaviour.retryOnNoFeedback} onChange={(v) => setB({ retryOnNoFeedback: v })} />
          <Check label="Fills optional fields" checked={p.behaviour.fillsOptionalFields} onChange={(v) => setB({ fillsOptionalFields: v })} />
          <Check label="Submits forms with Enter" checked={p.behaviour.submitWithEnter} onChange={(v) => setB({ submitWithEnter: v })} />
          <Check label="Needs to see the total before ordering" checked={p.behaviour.requiresTotalBeforeCommit} onChange={(v) => setB({ requiresTotalBeforeCommit: v })} />
        </div>
        <h3>Instructions and limits</h3>
        <div className="form-grid">
          <Area label="Traits and test instructions" hint="One per line. Given to the AI assistant as context." value={lines(p.traits)} onChange={(v) => setP({ ...p, traits: toLines(v) })} />
          <Area label="What this persona cannot simulate" hint="One per line. Shown with results." value={lines(p.simulationLimits)} onChange={(v) => setP({ ...p, simulationLimits: toLines(v) })} />
        </div>
        {save.isError && <ErrorBox error={save.error} />}
        <div className="row">
          <button className="btn btn-primary" type="submit" disabled={save.isPending}>{isNew ? 'Create persona' : 'Save new version'}</button>
          <button className="btn" type="button" onClick={onClose}>Cancel</button>
        </div>
      </form>
    </section>
  );
}

export function Text({ label, hint, value, onChange, required, wide }: { label: string; hint?: string; value: string; onChange: (v: string) => void; required?: boolean; wide?: boolean }) {
  return (
    <label className="field" style={wide ? { gridColumn: '1 / -1' } : undefined}>
      <span>{label}{required ? ' *' : ''} {hint && <span className="hint">{hint}</span>}</span>
      <input value={value ?? ''} onChange={(e) => onChange(e.target.value)} required={required} />
    </label>
  );
}
export function Num({ label, hint, value, onChange, min, max }: { label: string; hint?: string; value: number; onChange: (v: number) => void; min: number; max: number }) {
  return (
    <label className="field">
      <span>{label} {hint && <span className="hint">{hint}</span>}</span>
      <input type="number" value={value} min={min} max={max} onChange={(e) => onChange(Number(e.target.value))} />
    </label>
  );
}
export function Check({ label, hint, checked, onChange }: { label: string; hint?: string; checked: boolean; onChange: (v: boolean) => void }) {
  return (
    <label className="check">
      <input type="checkbox" checked={checked} onChange={(e) => onChange(e.target.checked)} />
      <span>{label}{hint && <span className="hint block small muted">{hint}</span>}</span>
    </label>
  );
}
export function Area({ label, hint, value, onChange, rows = 4 }: { label: string; hint?: string; value: string; onChange: (v: string) => void; rows?: number }) {
  return (
    <label className="field">
      <span>{label} {hint && <span className="hint">{hint}</span>}</span>
      <textarea rows={rows} value={value} onChange={(e) => onChange(e.target.value)} />
    </label>
  );
}
