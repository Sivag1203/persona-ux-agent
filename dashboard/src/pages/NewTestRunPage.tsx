import { useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router';
import { useMutation, useQuery } from '@tanstack/react-query';
import { api, type Preflight } from '../api';
import { ErrorBox, Icon, Loading, PageHead } from '../components';

type TargetKind = 'registered' | 'url';
type RunMode = 'journey' | 'explore';

export function NewTestRunPage() {
  const navigate = useNavigate();
  const targets = useQuery({ queryKey: ['targets'], queryFn: api.targets });
  const personas = useQuery({ queryKey: ['personas'], queryFn: () => api.personas(false) });
  const journeys = useQuery({ queryKey: ['journeys'], queryFn: () => api.journeys(false) });

  const [targetKind, setTargetKind] = useState<TargetKind>('registered');
  const [targetId, setTargetId] = useState<number | null>(null);
  const [url, setUrl] = useState('');
  const [mode, setMode] = useState<RunMode>('journey');
  const [journeyKey, setJourneyKey] = useState('');
  const [goal, setGoal] = useState('');
  const [successUrl, setSuccessUrl] = useState('');
  const [successText, setSuccessText] = useState('');
  const [startPath, setStartPath] = useState('');
  const [selected, setSelected] = useState<string[] | null>(null);
  const [decision, setDecision] = useState('scripted');
  const [name, setName] = useState('');
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [preflight, setPreflight] = useState<Preflight | null>(null);

  const start = useMutation({ mutationFn: api.startTestRun, onSuccess: (e) => navigate(`/test-runs/${e.id}`) });
  const check = useMutation({ mutationFn: api.preflight, onSuccess: setPreflight });

  if (targets.isPending || personas.isPending || journeys.isPending) return <Loading />;
  if (targets.isError) return <ErrorBox error={targets.error} />;
  if (personas.isError) return <ErrorBox error={personas.error} />;
  if (journeys.isError) return <ErrorBox error={journeys.error} />;

  const registered = targets.data.filter((t) => t.kind !== 'EXTERNAL');
  const effectiveTarget = targetId ?? registered[0]?.id ?? null;
  const target = registered.find((t) => t.id === effectiveTarget);
  const activePersonas = personas.data.filter((p) => p.active).map((p) => p.definition);
  const chosenPersonas = selected ?? activePersonas.slice(0, 3).map((p) => p.key);
  // Scripted journeys are tied to the app they were written for; goal journeys work on any allowed site.
  // Explore journeys are offered through the "Explore the site" mode, not in this list.
  const compatibleJourneys = journeys.data.filter((j) => j.active).map((j) => j.definition).filter((j) => j.type !== 'explore').filter((j) =>
    targetKind === 'url' ? j.type === 'goal' : j.type === 'goal' || !j.targetApp || j.targetApp === target?.appName);
  const usingCustomGoal = mode === 'journey' && journeyKey === '__goal';

  const body = () => ({
    name: name.trim() || undefined,
    targetId: targetKind === 'registered' ? effectiveTarget : undefined,
    url: targetKind === 'url' ? url.trim() : undefined,
    startPath: startPath.trim() || undefined,
    mode,
    journeyKey: mode === 'journey' && !usingCustomGoal ? journeyKey || compatibleJourneys[0]?.key : undefined,
    goal: usingCustomGoal ? goal.trim() : undefined,
    successUrlContains: usingCustomGoal ? successUrl.trim() || undefined : undefined,
    successText: usingCustomGoal ? successText.trim() || undefined : undefined,
    personaKeys: chosenPersonas,
    decisionMode: decision,
  });

  const validate = () => {
    const e: Record<string, string> = {};
    if (targetKind === 'url') {
      if (!url.trim()) e.url = 'Enter the website address.';
      else if (!/^https?:\/\/[^\s/$.?#].[^\s]*$/i.test(url.trim())) e.url = 'Enter a full address starting with https:// (or http:// where allowed).';
    } else if (!effectiveTarget) e.target = 'Choose an application.';
    if (mode === 'journey' && !usingCustomGoal && !(journeyKey || compatibleJourneys[0])) e.journey = 'No journey is available for this target. Describe a goal or use Explore.';
    if (usingCustomGoal) {
      if (goal.trim().length < 10) e.goal = 'Describe the goal in a sentence, e.g. “Find a product, add it to the cart and reach the cart page.”';
      if (!successUrl.trim() && !successText.trim()) e.success = 'Give at least one way to recognise success (address contains, or text visible).';
    }
    if (chosenPersonas.length === 0) e.personas = 'Choose at least one persona.';
    setErrors(e);
    return Object.keys(e).length === 0;
  };

  const submit = async (ev: FormEvent) => {
    ev.preventDefault();
    if (!validate()) return;
    const pf = await check.mutateAsync(body());
    if (pf.ok) start.mutate(body());
  };

  const toggle = (key: string) => setSelected(chosenPersonas.includes(key) ? chosenPersonas.filter((k) => k !== key) : [...chosenPersonas, key]);

  return (
    <>
      <PageHead crumbs={<><Link to="/test-runs">Test runs</Link> / New</>} title="New UX test run"
        lead="Choose what to test, how, and with which personas. Each persona runs in its own isolated browser." />
      <form onSubmit={submit} noValidate>
        <fieldset>
          <legend>1. What to test</legend>
          <div className="segmented" role="group" aria-label="Target type">
            <button type="button" aria-pressed={targetKind === 'registered'} onClick={() => setTargetKind('registered')}>Registered app</button>
            <button type="button" aria-pressed={targetKind === 'url'} onClick={() => { setTargetKind('url'); setDecision(decision); }}>Website address</button>
          </div>
          {targetKind === 'registered' ? (
            <div className="choices" style={{ marginTop: 12 }}>
              {registered.map((t) => (
                <label key={t.id} className="choice-card">
                  <input type="radio" name="target" checked={effectiveTarget === t.id} onChange={() => setTargetId(t.id)} />
                  <span>
                    <strong>{t.appName} — {t.versionLabel}</strong>
                    <span className="muted small block">{t.baseUrl}</span>
                  </span>
                </label>
              ))}
              {errors.target && <p className="field-error">{errors.target}</p>}
            </div>
          ) : (
            <div style={{ marginTop: 12 }}>
              <label className="field">
                <span>Website address <span className="hint">The browser stays on this site. Private, local and cloud-metadata addresses are refused.</span></span>
                <input type="url" inputMode="url" value={url} onChange={(e) => setUrl(e.target.value)} placeholder="https://www.example.com/"
                  aria-invalid={!!errors.url} aria-describedby={errors.url ? 'url-err' : undefined} />
                {errors.url && <p id="url-err" className="field-error">{errors.url}</p>}
              </label>
              <p className="small muted">
                Supported: public websites that load in a normal browser without sign-in, CAPTCHA or payment. The agent never submits payments, deletes data or
                types passwords on external sites, and reports honestly when a site blocks automation.
              </p>
            </div>
          )}
          <label className="field" style={{ marginTop: 10, maxWidth: 420 }}>
            <span>Start page <span className="hint">(optional path, e.g. /shop)</span></span>
            <input value={startPath} onChange={(e) => setStartPath(e.target.value)} placeholder="/" />
          </label>
        </fieldset>

        <fieldset>
          <legend>2. How to test</legend>
          <div className="choices">
            <label className="choice-card">
              <input type="radio" name="mode" checked={mode === 'journey'} onChange={() => setMode('journey')} />
              <span>
                <strong>Test a journey</strong>
                <span className="muted small block">Follow a saved journey, or describe a goal and how to recognise success.</span>
              </span>
            </label>
            <label className="choice-card">
              <input type="radio" name="mode" checked={mode === 'explore'} onChange={() => setMode('explore')} />
              <span>
                <strong>Explore the site</strong>
                <span className="muted small block">Visit a few pages through their links and check accessibility and usability. Never submits forms.</span>
              </span>
            </label>
          </div>
          {mode === 'journey' && (
            <div style={{ marginTop: 12 }}>
              <label className="field" style={{ maxWidth: 560 }}>
                <span>Journey</span>
                <select value={journeyKey || compatibleJourneys[0]?.key || '__goal'} onChange={(e) => setJourneyKey(e.target.value)} aria-invalid={!!errors.journey}>
                  {compatibleJourneys.map((j) => (
                    <option key={j.key} value={j.key}>
                      {j.name} — {j.goal}
                    </option>
                  ))}
                  <option value="__goal">Describe a goal for this run…</option>
                </select>
                {errors.journey && <p className="field-error">{errors.journey}</p>}
              </label>
              {(usingCustomGoal || compatibleJourneys.length === 0) && (
                <div className="form-grid">
                  <label className="field" style={{ gridColumn: '1 / -1' }}>
                    <span>Goal <span className="hint">What should the persona try to do?</span></span>
                    <textarea rows={2} value={goal} onChange={(e) => { setJourneyKey('__goal'); setGoal(e.target.value); }} aria-invalid={!!errors.goal} />
                    {errors.goal && <p className="field-error">{errors.goal}</p>}
                  </label>
                  <label className="field">
                    <span>Success when the address contains</span>
                    <input value={successUrl} onChange={(e) => { setJourneyKey('__goal'); setSuccessUrl(e.target.value); }} placeholder="/cart" />
                  </label>
                  <label className="field">
                    <span>…or this text is visible</span>
                    <input value={successText} onChange={(e) => { setJourneyKey('__goal'); setSuccessText(e.target.value); }} placeholder="Your basket" />
                  </label>
                  {errors.success && <p className="field-error" style={{ gridColumn: '1 / -1' }}>{errors.success}</p>}
                  <p className="small muted" style={{ gridColumn: '1 / -1' }}>Goal journeys need the AI assistant to choose actions; every action is still checked by the safety rules.</p>
                </div>
              )}
            </div>
          )}
        </fieldset>

        <fieldset>
          <legend>3. Personas</legend>
          <div className="choices">
            {activePersonas.map((p) => (
              <label key={p.key} className="choice-card">
                <input type="checkbox" checked={chosenPersonas.includes(p.key)} onChange={() => toggle(p.key)} />
                <span>
                  <strong>{p.name} — {p.title}</strong>
                  <span className="muted small block">{p.summary}</span>
                </span>
              </label>
            ))}
          </div>
          {errors.personas && <p className="field-error">{errors.personas}</p>}
        </fieldset>

        <fieldset>
          <legend>4. Options</legend>
          <div className="form-grid">
            <label className="field">
              <span>Test name <span className="hint">(optional)</span></span>
              <input value={name} onChange={(e) => setName(e.target.value)} maxLength={120} placeholder="Checkout before release 2.4" />
            </label>
            <div className="field">
              <span className="field-label">Decisions</span>
              <label className="check">
                <input type="radio" name="decision" checked={decision === 'scripted'} onChange={() => setDecision('scripted')} />
                <span>Deterministic rules (no AI, repeatable)</span>
              </label>
              <label className="check">
                <input type="radio" name="decision" checked={decision === 'ai-guided'} onChange={() => setDecision('ai-guided')} />
                <span>AI-assisted (Gemini helps with unclear choices; falls back to rules if unavailable)</span>
              </label>
            </div>
          </div>
        </fieldset>

        {preflight && (
          <section className={`notice ${preflight.ok ? 'ok' : 'bad'}`} aria-live="polite">
            <strong>{preflight.ok ? 'Checks passed.' : 'This run cannot start yet:'}</strong>
            <ul style={{ margin: '6px 0 0' }}>
              {preflight.checks.map((c) => (
                <li key={c.name}>
                  {c.ok ? '✓' : '✗'} {c.message}
                </li>
              ))}
            </ul>
          </section>
        )}
        {check.isError && <ErrorBox error={check.error} />}
        {start.isError && <ErrorBox error={start.error} />}
        <div className="row">
          <button className="btn btn-primary" type="submit" disabled={start.isPending || check.isPending}>
            <Icon name="play" /> {start.isPending || check.isPending ? 'Checking…' : 'Start UX test'}
          </button>
          <button className="btn" type="button" disabled={check.isPending} onClick={() => validate() && check.mutate(body())}>
            Check configuration
          </button>
        </div>
      </form>
    </>
  );
}
