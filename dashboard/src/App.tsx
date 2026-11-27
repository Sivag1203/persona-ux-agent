import { Link, NavLink, Navigate, Route, Routes, useParams } from 'react-router';
import { useAuth } from './auth';
import { Icon, Menu, ThemeToggle } from './components';
import { OverviewPage } from './pages/OverviewPage';
import { TestRunsPage } from './pages/TestRunsPage';
import { NewTestRunPage } from './pages/NewTestRunPage';
import { TestRunPage } from './pages/TestRunPage';
import { ReplayPage } from './pages/ReplayPage';
import { IssuesPage } from './pages/IssuesPage';
import { IssueDetailPage } from './pages/IssueDetailPage';
import { PersonasPage } from './pages/PersonasPage';
import { JourneysPage } from './pages/JourneysPage';
import { ComparePage } from './pages/ComparePage';
import { AdminPage } from './pages/AdminPage';

export function App() {
  const { me, hasRole, signOut } = useAuth();
  return (
    <>
      <a className="skip-link" href="#main">
        Skip to content
      </a>
      <header className="shell-header">
        <div className="shell-inner">
          <Link to="/" className="brand">
            <span className="brand-mark" aria-hidden="true">UX</span>
            <span>Persona UX Agent</span>
            <span className="sr-only">, home</span>
          </Link>
          <nav className="main-nav" aria-label="Main">
            <NavLink to="/" end>Overview</NavLink>
            <NavLink to="/test-runs">Test runs</NavLink>
            <NavLink to="/issues">Issues</NavLink>
            <NavLink to="/personas">Personas</NavLink>
            <NavLink to="/journeys">Journeys</NavLink>
            <NavLink to="/compare">Compare</NavLink>
            {hasRole('ADMIN') && <NavLink to="/admin">Administration</NavLink>}
          </nav>
          <div className="shell-actions">
            {hasRole('TESTER') && (
              <Link className="btn btn-primary" to="/test-runs/new">
                <Icon name="plus" /> New UX test run
              </Link>
            )}
            <ThemeToggle />
            <Menu label={me?.displayName ?? 'Account'} icon="user" buttonClass="btn btn-ghost">
              <span className="muted small" style={{ padding: '6px 10px', display: 'block' }}>
                Signed in as {me?.username} · {me?.roles.map((r) => r.toLowerCase()).join(', ')}
              </span>
              <button type="button" onClick={() => void signOut()}>
                <Icon name="logout" /> Sign out
              </button>
            </Menu>
          </div>
        </div>
      </header>
      <main id="main" className="main" tabIndex={-1}>
        <Routes>
          <Route path="/" element={<OverviewPage />} />
          <Route path="/test-runs" element={<TestRunsPage />} />
          <Route path="/test-runs/new" element={<NewTestRunPage />} />
          <Route path="/test-runs/:id" element={<TestRunPage />} />
          <Route path="/runs/:id" element={<ReplayPage />} />
          <Route path="/issues" element={<IssuesPage />} />
          <Route path="/issues/:id" element={<IssueDetailPage />} />
          <Route path="/personas" element={<PersonasPage />} />
          <Route path="/journeys" element={<JourneysPage />} />
          <Route path="/compare" element={<ComparePage />} />
          <Route path="/admin" element={hasRole('ADMIN') ? <AdminPage /> : <Navigate to="/" replace />} />
          {/* Old links keep working. */}
          <Route path="/evaluations/new" element={<Navigate to="/test-runs/new" replace />} />
          <Route path="/evaluations/:id" element={<RedirectWithId to="/test-runs/" />} />
          <Route path="/evaluations/:id/findings" element={<RedirectWithId to="/issues?run=" />} />
          <Route path="/findings/:id" element={<RedirectWithId to="/issues/" />} />
          <Route path="/catalog" element={<Navigate to="/personas" replace />} />
          <Route path="*" element={<p>Page not found. <Link to="/">Go to the overview</Link>.</p>} />
        </Routes>
      </main>
    </>
  );
}

function RedirectWithId({ to }: { to: string }) {
  const { id = '' } = useParams();
  return <Navigate to={`${to}${id}`} replace />;
}
