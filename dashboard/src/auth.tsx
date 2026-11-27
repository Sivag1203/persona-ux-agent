import { createContext, useContext, useEffect, useState, type FormEvent, type ReactNode } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api, ApiError, SIGNED_OUT_EVENT, type Me } from './api';
import { ThemeToggle } from './components';

interface AuthState {
  me: Me | null;
  hasRole: (role: string) => boolean;
  signOut: () => Promise<void>;
}

const AuthContext = createContext<AuthState>({ me: null, hasRole: () => false, signOut: async () => {} });

export const useAuth = () => useContext(AuthContext);

/** Loads the current user; shows the sign-in page when there is no session. Server-side checks still apply to every call. */
export function AuthGate({ children }: { children: ReactNode }) {
  const qc = useQueryClient();
  const me = useQuery({ queryKey: ['me'], queryFn: api.me, retry: false, staleTime: 60_000 });
  // A local flag, not only the query cache: clearing the cache detaches the query this component observes, so a cache
  // update alone did not re-render and the app stayed on screen after the session ended.
  const [sessionEnded, setSessionEnded] = useState(false);

  useEffect(() => {
    const onSignedOut = () => {
      setSessionEnded(true);
      qc.setQueryData(['me'], null);
    };
    window.addEventListener(SIGNED_OUT_EVENT, onSignedOut);
    return () => window.removeEventListener(SIGNED_OUT_EVENT, onSignedOut);
  }, [qc]);

  if (sessionEnded) {
    return (
      <LoginPage
        onSignedIn={(u) => {
          qc.setQueryData(['me'], u);
          setSessionEnded(false);
        }}
      />
    );
  }
  if (me.isPending) {
    return (
      <p className="muted" role="status" style={{ padding: 24 }}>
        Loading…
      </p>
    );
  }
  const user = me.data ?? null;
  if (!user || (me.isError && me.error instanceof ApiError && me.error.status === 401)) {
    return <LoginPage onSignedIn={(u) => qc.setQueryData(['me'], u)} />;
  }
  const state: AuthState = {
    me: user,
    hasRole: (role) => user.roles.includes(role) || user.roles.includes('ADMIN'),
    signOut: async () => {
      try {
        await api.logout();
      } catch {
        // The session may already be gone; the sign-in page is shown either way.
      } finally {
        qc.clear();
        // Full page load to the start page: shows the sign-in page and leaves no previous user's data in memory.
        window.location.replace('/');
      }
    },
  };
  return <AuthContext.Provider value={state}>{children}</AuthContext.Provider>;
}

function LoginPage({ onSignedIn }: { onSignedIn: (me: Me) => void }) {
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const status = useQuery({ queryKey: ['auth-status'], queryFn: api.authStatus, retry: false });

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    if (!username.trim() || !password) {
      setError('Enter your username and password.');
      return;
    }
    setBusy(true);
    try {
      onSignedIn(await api.login(username.trim(), password));
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Sign-in failed.');
    } finally {
      setBusy(false);
    }
  };

  return (
    <main className="login-wrap">
      <div style={{ position: 'fixed', top: 12, right: 12 }}>
        <ThemeToggle />
      </div>
      <form className="login-card" onSubmit={submit} noValidate aria-labelledby="login-h">
        <div className="brand" style={{ marginBottom: 16 }}>
          <span className="brand-mark" aria-hidden="true">UX</span>
          <span>Persona UX Agent</span>
        </div>
        <h1 id="login-h">Sign in</h1>
        <p className="muted">UX test runs, issues and review for QA teams.</p>
        {status.data?.setupRequired && (
          <div className="notice warn">
            No accounts exist yet. An administrator must set <code>INITIAL_ADMIN_USERNAME</code> and <code>INITIAL_ADMIN_PASSWORD</code> and restart
            the backend to create the first account.
          </div>
        )}
        <label className="field">
          <span>Username</span>
          <input autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} aria-invalid={!!error} />
        </label>
        <label className="field">
          <span>Password</span>
          <input type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} aria-invalid={!!error} />
        </label>
        {error && (
          <p className="field-error" role="alert">
            {error}
          </p>
        )}
        <button className="btn btn-primary" type="submit" disabled={busy} style={{ width: '100%', justifyContent: 'center', marginTop: 6 }}>
          {busy ? 'Signing in…' : 'Sign in'}
        </button>
      </form>
    </main>
  );
}
