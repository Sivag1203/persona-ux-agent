import { useQuery } from '@tanstack/react-query';
import { api } from '../api';
import { ErrorBox, Loading } from '../components';

export function CatalogPage() {
  const personas = useQuery({ queryKey: ['personas'], queryFn: api.personas });
  const journeys = useQuery({ queryKey: ['journeys'], queryFn: api.journeys });

  return (
    <>
      <h1>Personas &amp; journeys</h1>
      <p className="lead">
        Personas are enforced configurations (browser conditions, input constraints, thresholds) — not people. Defined in versioned YAML under{' '}
        <code>backend/src/main/resources/catalog</code>.
      </p>
      <h2>Personas</h2>
      {personas.isPending && <Loading />}
      {personas.isError && <ErrorBox error={personas.error} />}
      <div className="catalog-grid">
        {personas.data?.map((p) => (
          <article key={p.key} className="card">
            <h3>
              {p.name} — {p.title} <span className="muted small">v{p.version}</span>
            </h3>
            <p>{p.summary}</p>
            <p className="small">
              <strong>Goal:</strong> {p.goal}
            </p>
            <p className="small">
              <strong>Simulated conditions:</strong> {p.browser.zoomDescription}, viewport {p.browser.viewportWidth}×{p.browser.viewportHeight}, locale {p.browser.locale},{' '}
              {p.input.keyboardOnly ? 'keyboard only (pointer actions are refused)' : 'mouse and keyboard'}, reduced motion {p.browser.reducedMotion}
            </p>
            <details>
              <summary>Behaviour rules</summary>
              <ul className="small">
                {Object.entries(p.behaviour).map(([k, v]) => (
                  <li key={k}>
                    <code>{k}</code>: {String(v)}
                  </li>
                ))}
              </ul>
            </details>
            <details>
              <summary>Likely failures and friction signals</summary>
              <ul className="small">
                {[...p.likelyFailures, ...p.frictionSignals].map((t) => (
                  <li key={t}>{t}</li>
                ))}
              </ul>
            </details>
            <details>
              <summary>What this persona cannot simulate</summary>
              <ul className="small">
                {p.simulationLimits.map((t) => (
                  <li key={t}>{t}</li>
                ))}
              </ul>
            </details>
          </article>
        ))}
      </div>
      <h2>Journeys</h2>
      {journeys.isPending && <Loading />}
      {journeys.isError && <ErrorBox error={journeys.error} />}
      <div className="catalog-grid">
        {journeys.data?.map((j) => (
          <article key={j.key} className="card">
            <h3>
              {j.name} {j.primary ? '(primary)' : ''} <span className="muted small">v{j.version}</span>
            </h3>
            <p>{j.goal}</p>
            <p className="small muted">{j.description}</p>
            <ol className="small">
              {j.milestones.map((m) => (
                <li key={m.id}>
                  {m.id}: {m.name}
                </li>
              ))}
            </ol>
          </article>
        ))}
      </div>
    </>
  );
}
