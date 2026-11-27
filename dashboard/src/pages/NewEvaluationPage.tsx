import { useState, type FormEvent } from 'react';
import { useNavigate } from 'react-router';
import { useMutation, useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { ErrorBox, Loading } from '../components';

export function NewEvaluationPage() {
  const navigate = useNavigate();
  const targets = useQuery({ queryKey: ['targets'], queryFn: api.targets });
  const personas = useQuery({ queryKey: ['personas'], queryFn: api.personas });
  const journeys = useQuery({ queryKey: ['journeys'], queryFn: api.journeys });
  const status = useQuery({ queryKey: ['status'], queryFn: api.status });

  const [targetId, setTargetId] = useState<number | null>(null);
  const [selectedJourneys, setSelectedJourneys] = useState<string[]>(['purchase']);
  const [selectedPersonas, setSelectedPersonas] = useState<string[] | null>(null);
  const [mode, setMode] = useState<string>('scripted');
  const [formError, setFormError] = useState<string | null>(null);

  const create = useMutation({
    mutationFn: api.createEvaluation,
    onSuccess: (e) => navigate(`/evaluations/${e.id}`),
  });

  if (targets.isPending || personas.isPending || journeys.isPending) return <Loading />;
  if (targets.isError) return <ErrorBox error={targets.error} />;
  if (personas.isError) return <ErrorBox error={personas.error} />;
  if (journeys.isError) return <ErrorBox error={journeys.error} />;

  const effectiveTarget = targetId ?? targets.data[0]?.id ?? null;
  const effectivePersonas = selectedPersonas ?? personas.data.map((p) => p.key);
  const runCount = selectedJourneys.length * effectivePersonas.length;
  const aiConfigured = status.data?.ai.configured ?? false;

  const toggle = (list: string[], key: string) => (list.includes(key) ? list.filter((k) => k !== key) : [...list, key]);

  const submit = (ev: FormEvent) => {
    ev.preventDefault();
    setFormError(null);
    if (!effectiveTarget) return setFormError('Choose a target version.');
    if (selectedJourneys.length === 0) return setFormError('Choose at least one journey.');
    if (effectivePersonas.length === 0) return setFormError('Choose at least one persona.');
    create.mutate({ targetId: effectiveTarget, journeyKeys: selectedJourneys, personaKeys: effectivePersonas, mode });
  };

  return (
    <>
      <h1>New evaluation</h1>
      <p className="lead">Each selected persona runs each selected journey in its own real Chromium browser.</p>
      <form onSubmit={submit} className="form" noValidate>
        <fieldset>
          <legend>Target version</legend>
          {targets.data.map((t) => (
            <label key={t.id} className="choice">
              <input type="radio" name="target" checked={effectiveTarget === t.id} onChange={() => setTargetId(t.id)} />
              <span>
                <strong>
                  {t.appName} — {t.versionLabel}
                </strong>
                <span className="muted block">{t.baseUrl}</span>
              </span>
            </label>
          ))}
        </fieldset>

        <fieldset>
          <legend>Journeys</legend>
          {journeys.data.map((j) => (
            <label key={j.key} className="choice">
              <input type="checkbox" checked={selectedJourneys.includes(j.key)} onChange={() => setSelectedJourneys(toggle(selectedJourneys, j.key))} />
              <span>
                <strong>
                  {j.name}
                  {j.primary ? ' (primary)' : ''}
                </strong>
                <span className="muted block">{j.goal}</span>
              </span>
            </label>
          ))}
        </fieldset>

        <fieldset>
          <legend>Personas</legend>
          {personas.data.map((p) => (
            <label key={p.key} className="choice">
              <input type="checkbox" checked={effectivePersonas.includes(p.key)} onChange={() => setSelectedPersonas(toggle(effectivePersonas, p.key))} />
              <span>
                <strong>
                  {p.name} — {p.title}
                </strong>
                <span className="muted block">{p.summary}</span>
              </span>
            </label>
          ))}
        </fieldset>

        <fieldset>
          <legend>Decision mode</legend>
          <label className="choice">
            <input type="radio" name="mode" checked={mode === 'scripted'} onChange={() => setMode('scripted')} />
            <span>
              <strong>Scripted (no AI)</strong>
              <span className="muted block">Deterministic persona rules only. Fast, reproducible, uses no model quota.</span>
            </span>
          </label>
          <label className="choice">
            <input type="radio" name="mode" checked={mode === 'ai-guided'} onChange={() => setMode('ai-guided')} />
            <span>
              <strong>AI-guided (Gemini)</strong>
              <span className="muted block">
                Gemini chooses between ambiguous controls and writes persona-grounded notes. Every proposed action is validated
                before it runs; when AI is unavailable or out of budget the run continues with labelled scripted fallbacks.
                {aiConfigured ? '' : ' AI is not configured right now, so every AI step would fall back.'}
              </span>
            </span>
          </label>
        </fieldset>

        {formError && (
          <p className="field-error" role="alert">
            {formError}
          </p>
        )}
        {create.isError && <ErrorBox error={create.error} />}
        <button className="btn btn-primary" type="submit" disabled={create.isPending}>
          {create.isPending ? 'Starting…' : `Start ${runCount} run${runCount === 1 ? '' : 's'}`}
        </button>
      </form>
    </>
  );
}
