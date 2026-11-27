import { NavLink, Route, Routes } from 'react-router';
import { OverviewPage } from './pages/OverviewPage';
import { NewEvaluationPage } from './pages/NewEvaluationPage';
import { EvaluationPage } from './pages/EvaluationPage';
import { RunReplayPage } from './pages/RunReplayPage';
import { FindingsPage } from './pages/FindingsPage';
import { FindingDetailPage } from './pages/FindingDetailPage';
import { ComparePage } from './pages/ComparePage';
import { CatalogPage } from './pages/CatalogPage';

export function App() {
  return (
    <>
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <header className="app-header">
        <div className="wrap header-inner">
          <NavLink to="/" className="brand">
            Persona UX Agent
          </NavLink>
          <nav aria-label="Main">
            <NavLink to="/" end>
              Overview
            </NavLink>
            <NavLink to="/evaluations/new">New evaluation</NavLink>
            <NavLink to="/compare">Compare versions</NavLink>
            <NavLink to="/catalog">Personas &amp; journeys</NavLink>
          </nav>
        </div>
      </header>
      <main id="main" className="wrap">
        <Routes>
          <Route path="/" element={<OverviewPage />} />
          <Route path="/evaluations/new" element={<NewEvaluationPage />} />
          <Route path="/evaluations/:id" element={<EvaluationPage />} />
          <Route path="/evaluations/:id/findings" element={<FindingsPage />} />
          <Route path="/runs/:id" element={<RunReplayPage />} />
          <Route path="/findings/:id" element={<FindingDetailPage />} />
          <Route path="/compare" element={<ComparePage />} />
          <Route path="/catalog" element={<CatalogPage />} />
          <Route path="*" element={<p>Page not found.</p>} />
        </Routes>
      </main>
    </>
  );
}
