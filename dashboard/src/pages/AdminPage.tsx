import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, type AppUser } from '../api';
import { Badge, ErrorBox, Loading, PageHead } from '../components';
import { formatDate } from '../format';

const ROLES = [
  ['TESTER', 'Tester — runs, personas, journeys'],
  ['REVIEWER', 'Reviewer — review decisions, severity/priority, Jira'],
  ['ADMIN', 'Administrator — users, diagnostics'],
] as const;

export function AdminPage() {
  return (
    <>
      <PageHead title="Administration" lead="Accounts, integrations and service health. Only administrators see this page." />
      <Users />
      <JiraSettings />
      <Diagnostics />
    </>
  );
}

function Users() {
  const qc = useQueryClient();
  const users = useQuery({ queryKey: ['users'], queryFn: api.users });
  const [form, setForm] = useState({ username: '', displayName: '', password: '', roles: ['TESTER'] as string[] });
  const create = useMutation({ mutationFn: () => api.createUser(form), onSuccess: () => { qc.invalidateQueries({ queryKey: ['users'] }); setForm({ username: '', displayName: '', password: '', roles: ['TESTER'] }); } });
  const update = useMutation({ mutationFn: ({ id, body }: { id: number; body: Record<string, unknown> }) => api.updateUser(id, body), onSuccess: () => qc.invalidateQueries({ queryKey: ['users'] }) });
  const toggleRole = (u: AppUser, role: string) => update.mutate({ id: u.id, body: { roles: u.roles.includes(role) ? u.roles.filter((r) => r !== role) : [...u.roles, role] } });
  const submit = (e: FormEvent) => {
    e.preventDefault();
    create.mutate();
  };
  return (
    <section className="panel" aria-labelledby="users-h">
      <h2 id="users-h">Users</h2>
      {users.isPending && <Loading />}
      {users.isError && <ErrorBox error={users.error} />}
      {users.data && (
        <div className="table-wrap">
          <table className="table">
            <thead>
              <tr>
                <th scope="col">User</th>
                {ROLES.map(([r]) => <th key={r} scope="col">{r.toLowerCase()}</th>)}
                <th scope="col">Last sign-in</th>
                <th scope="col">Status</th>
              </tr>
            </thead>
            <tbody>
              {users.data.map((u) => (
                <tr key={u.id}>
                  <td>{u.displayName}<span className="muted small block">{u.username}</span></td>
                  {ROLES.map(([r]) => (
                    <td key={r}>
                      <input type="checkbox" checked={u.roles.includes(r)} onChange={() => toggleRole(u, r)} aria-label={`${r.toLowerCase()} role for ${u.username}`} />
                    </td>
                  ))}
                  <td className="small">{formatDate(u.lastLoginAt)}</td>
                  <td>
                    <button className="btn btn-sm" onClick={() => update.mutate({ id: u.id, body: { enabled: !u.enabled } })}>
                      {u.enabled ? 'Disable' : 'Enable'}
                    </button>{' '}
                    <Badge tone={u.enabled ? 'ok' : 'neutral'}>{u.enabled ? 'Active' : 'Disabled'}</Badge>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {update.isError && <ErrorBox error={update.error} />}
      <h3 style={{ marginTop: 16 }}>Add a user</h3>
      <form onSubmit={submit} noValidate>
        <div className="form-grid">
          <label className="field"><span>Username <span className="hint">lowercase, 3–40 characters</span></span>
            <input value={form.username} onChange={(e) => setForm({ ...form, username: e.target.value })} autoComplete="off" /></label>
          <label className="field"><span>Display name</span>
            <input value={form.displayName} onChange={(e) => setForm({ ...form, displayName: e.target.value })} /></label>
          <label className="field"><span>Initial password <span className="hint">at least 12 characters</span></span>
            <input type="password" value={form.password} onChange={(e) => setForm({ ...form, password: e.target.value })} autoComplete="new-password" /></label>
        </div>
        <fieldset>
          <legend>Roles</legend>
          {ROLES.map(([r, text]) => (
            <label key={r} className="check">
              <input type="checkbox" checked={form.roles.includes(r)} onChange={() => setForm({ ...form, roles: form.roles.includes(r) ? form.roles.filter((x) => x !== r) : [...form.roles, r] })} />
              <span>{text}</span>
            </label>
          ))}
        </fieldset>
        {create.isError && <ErrorBox error={create.error} />}
        <button className="btn btn-primary" type="submit" disabled={create.isPending}>Add user</button>
      </form>
    </section>
  );
}

function JiraSettings() {
  const status = useQuery({ queryKey: ['jira-status'], queryFn: api.jiraStatus });
  const test = useMutation({ mutationFn: api.jiraTest });
  return (
    <section className="panel" aria-labelledby="jira-h">
      <h2 id="jira-h">Jira integration</h2>
      {status.isPending && <Loading />}
      {status.isError && <ErrorBox error={status.error} />}
      {status.data && (status.data.configured ? (
        <>
          <p>
            Connected to <strong>{status.data.baseUrl}</strong> ({status.data.deployment}), project <strong>{status.data.projectKey}</strong>, issue type{' '}
            <strong>{status.data.issueType}</strong>. Credentials are kept on the server and are never shown here.
          </p>
          <button className="btn" onClick={() => test.mutate()} disabled={test.isPending}>Test connection</button>
          {test.data && <p className={`notice ${test.data.ok ? 'ok' : 'bad'}`} role="status">{test.data.message}</p>}
          {test.isError && <ErrorBox error={test.error} />}
        </>
      ) : (
        <p className="muted">
          Not configured. Set <code>JIRA_BASE_URL</code>, <code>JIRA_PROJECT_KEY</code>, <code>JIRA_EMAIL</code> and <code>JIRA_API_TOKEN</code> (Jira Cloud) on
          the backend and restart. See the README.
        </p>
      ))}
    </section>
  );
}

function Diagnostics() {
  const d = useQuery({ queryKey: ['diagnostics'], queryFn: api.diagnostics, refetchInterval: 30000 });
  return (
    <section className="panel" aria-labelledby="diag-h">
      <h2 id="diag-h">Service health</h2>
      {d.isPending && <Loading />}
      {d.isError && <ErrorBox error={d.error} />}
      {d.data && (
        <>
          <ul className="history">
            {d.data.checks.map((c) => (
              <li key={c.name}>
                <Badge tone={c.status === 'UP' ? 'ok' : c.status === 'DOWN' ? 'bad' : 'warn'}>{c.status}</Badge> <strong>{c.name}</strong>{' '}
                <span className="muted small">{c.detail}</span>
              </li>
            ))}
          </ul>
          <p className="small muted">
            AI assistant: {d.data.ai.configured ? 'configured' : 'not configured'} · {String(d.data.ai.callsToday)} of {String(d.data.ai.callsPerDay)} daily calls used
            {d.data.ai.lastError ? ` · last problem: ${String(d.data.ai.lastError)}` : ''}
          </p>
        </>
      )}
    </section>
  );
}
