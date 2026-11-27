// Typed client for the backend REST API (/api). Mirrors the Java records. Session cookie + CSRF header.

export type RunStatus = 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'ABANDONED' | 'FAILED' | 'ERROR' | 'CANCELLED' | 'TIMED_OUT';

export interface Me { username: string; displayName: string; roles: string[] }
export interface Target { id: number; appName: string; versionLabel: string; baseUrl: string; allowedOrigins: string[]; syntheticContent: boolean; kind?: string }

export interface Persona {
  key: string; version: number; name: string; title: string; summary: string; goal: string; context: string;
  browser: { viewportWidth: number; viewportHeight: number; deviceScaleFactor: number; reducedMotion: string; forcedColors: string; colorScheme: string; locale: string; zoomDescription: string };
  input: { keyboardOnly: boolean };
  behaviour: {
    stepBudget: number; maxRetriesPerElement: number; feedbackWaitMs: number; maxTabPresses: number; retryOnNoFeedback: boolean;
    fillsOptionalFields: boolean; submitWithEnter: boolean; requiresTotalBeforeCommit: boolean; languageLens: boolean;
    ambiguityStrategy: string; abandonAfterValidationErrors: number; abandonAfterUnnecessaryFields: number;
  };
  traits: string[]; likelyFailures: string[]; frictionSignals: string[]; simulationLimits: string[];
}

export interface Journey {
  key: string; version: number; name: string; goal: string; description: string; startPath: string; primary: boolean;
  type?: string; targetApp?: string | null; successCriteria?: { urlContains?: string | null; textVisible?: string | null } | null;
  milestones: { id: string; name: string; reached?: Record<string, unknown> }[];
  essentialData: string[]; testData?: Record<string, string[]>; forbiddenNamePatterns?: string[]; maxPages?: number | null;
  [k: string]: unknown;
}

export interface CatalogEntry<T> { definition: T; active: boolean; source: string; updatedAt: string; versions: number }

export interface Run {
  id: string; evaluationId: string; personaKey: string; personaVersion: number; journeyKey: string; journeyVersion: number;
  status: RunStatus; outcomeDetail: string | null; highestMilestone: number; milestonesTotal: number; stepCount: number;
  llmCalls: number; aiFallbacks: number; errorCode: string | null; errorMessage: string | null;
  createdAt: string; startedAt: string | null; finishedAt: string | null;
}

export interface Evaluation {
  id: string; name: string | null; status: string; mode: string; target: Target | null; journeyKeys: string[]; personaKeys: string[];
  findingsStatus: string; findingsMessage: string | null; cancelRequested: boolean; createdAt: string; startedAt: string | null;
  finishedAt: string | null; runs: Run[]; findingCounts: Record<string, number>;
}

export interface StepIssue { type: string; text: string; findingPublicId: string | null; findingId: number | null }
export interface StepView {
  seq: number; action: string; result: string; explanation: string | null; pageKey: string | null;
  screenshotArtifactId: string | null; decidedBy: string; issues: StepIssue[];
}
export interface Replay { run: Run; persona: Persona; journey: Journey; steps: StepView[] }

export interface Finding {
  id: number; publicId: string; evaluationId: string; fingerprint: string; journeyKey: string; pageKey: string | null;
  title: string; category: string; ruleId: string; wcagRefs: string[]; description: string; userImpact: string;
  /** Shown as "Expected behaviour" (field name kept for API compatibility). */
  suggestedFix: string; textSource: string; aiExplanation: Record<string, unknown> | null;
  technicalDetails: string | null;
  severity: string; suggestedSeverity: string; severityOverridden: boolean;
  priority: string; suggestedPriority: string; priorityOverridden: boolean; priorityScore: number;
  scoreBreakdown: Record<string, unknown>; confidence: number; evidenceTier: string; personasAffected: string[];
  occurrences: number; occurrence: string; previousFindingId: number | null; status: string; duplicateOfId: number | null;
  revision: number; version: number; createdAt: string; updatedAt: string;
}

export interface FindingListItem { finding: Finding; runName: string | null; targetLabel: string; runCreatedAt: string; jira?: JiraLink | null }

export interface Box { x: number; y: number; w: number; h: number; label?: string }
export interface Annotation { imageArtifactId: string | null; space: string | null; imageWidth: number; imageHeight: number; boxes: Box[]; pinpointed: boolean; note: string }
export interface Evidence {
  observationId: number; runId: string; personaKey: string; stepSeq: number | null; type: string; tier: string;
  pageKey: string | null; targetDescriptor: string | null; summary: string; data: Record<string, unknown>; artifactId: string | null;
  screenshotArtifactId: string | null;
}
export interface EvidenceView { evidence: Evidence; explanation: string | null; annotation: Annotation }

export interface ReviewEvent {
  id: number; findingId: number; action: string; fromStatus: string; toStatus: string; reviewer: string; comment: string | null;
  field: string | null; oldValue: string | null; newValue: string | null; createdAt: string;
}

export interface JiraLink { state: string; issueKey: string | null; issueUrl: string | null; message: string | null; updatedAt: string | null }

export interface FindingDetail {
  finding: Finding; evidence: EvidenceView[]; reviews: ReviewEvent[]; canReview: boolean;
  duplicateOf?: { id: number; publicId: string; title: string };
  previousOccurrence?: { id: number; publicId: string; status: string; createdAt: string };
  run?: { id: string; name: string | null; createdAt: string; mode: string; target?: string };
  jira?: JiraLink | null; jiraConfigured?: boolean;
}

export interface Overview {
  openIssues: number; needsReview: number; highPriorityOpen: number; acceptedNotFixed: number; totalRuns: number; activeRuns: number;
  countsBasis: string;
  topIssues: { id: number; publicId: string; title: string; severity: string; priority: string; status: string }[];
  activity: { at: string; kind: string; text: string; link: string }[];
}

export interface ComparisonItem { status: string; fingerprint: string; ruleId: string; title: string; severity: string; journeyKey: string; pages: string[]; base: Finding | null; target: Finding | null }
export interface Comparison { counts: Record<string, number>; items: ComparisonItem[]; note: string; journeys: string[] }

export interface PreflightCheck { name: string; ok: boolean; message: string }
export interface Preflight { ok: boolean; checks: PreflightCheck[]; target?: Target | null }

export interface AppUser { id: number; username: string; displayName: string; roles: string[]; enabled: boolean; createdAt: string; lastLoginAt: string | null }

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

/** Fired when the server says the session is gone, so the app can show the sign-in page. */
export const SIGNED_OUT_EVENT = 'uxagent:signed-out';

function csrfToken(): string | null {
  const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
  return m ? decodeURIComponent(m[1]) : null;
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const method = (init?.method ?? 'GET').toUpperCase();
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (init?.body) headers['Content-Type'] = 'application/json';
  if (method !== 'GET') {
    let token = csrfToken();
    if (!token) {
      await fetch('/api/auth/csrf', { credentials: 'same-origin' });
      token = csrfToken();
    }
    if (token) headers['X-XSRF-TOKEN'] = token;
  }
  const res = await fetch(path, { credentials: 'same-origin', ...init, headers: { ...headers, ...(init?.headers as Record<string, string>) } });
  if (!res.ok) {
    let message = res.status === 403 ? 'You do not have permission to do this.' : `${res.status} ${res.statusText}`;
    try {
      const body = await res.json();
      message = body.detail || body.message || message;
    } catch {
      // not JSON
    }
    if (res.status === 401 && !path.startsWith('/api/auth/')) window.dispatchEvent(new Event(SIGNED_OUT_EVENT));
    throw new ApiError(res.status, message);
  }
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

const post = <T>(path: string, body?: unknown) => request<T>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) });
const put = <T>(path: string, body: unknown) => request<T>(path, { method: 'PUT', body: JSON.stringify(body) });
const qs = (params: Record<string, string | undefined>) => {
  const q = new URLSearchParams(Object.entries(params).filter(([, v]) => v) as [string, string][]).toString();
  return q ? `?${q}` : '';
};

export const api = {
  me: () => request<Me>('/api/auth/me'),
  authStatus: () => request<{ setupRequired: boolean }>('/api/auth/status'),
  login: (username: string, password: string) => post<Me>('/api/auth/login', { username, password }),
  logout: () => post<void>('/api/auth/logout'),

  overview: () => request<Overview>('/api/overview'),
  targets: () => request<Target[]>('/api/targets'),
  personas: (all = false) => request<CatalogEntry<Persona>[]>(`/api/personas${all ? '?includeInactive=true' : ''}`),
  persona: (key: string) => request<CatalogEntry<Persona>>(`/api/personas/${key}`),
  savePersona: (p: Persona, isNew: boolean) => (isNew ? post<CatalogEntry<Persona>>('/api/personas', p) : put<CatalogEntry<Persona>>(`/api/personas/${p.key}`, p)),
  duplicatePersona: (key: string) => post<CatalogEntry<Persona>>(`/api/personas/${key}/duplicate`),
  setPersonaActive: (key: string, active: boolean) => post<CatalogEntry<Persona>>(`/api/personas/${key}/active`, { active }),
  journeys: (all = false) => request<CatalogEntry<Journey>[]>(`/api/journeys${all ? '?includeInactive=true' : ''}`),
  journey: (key: string) => request<CatalogEntry<Journey>>(`/api/journeys/${key}`),
  saveJourney: (j: Journey, isNew: boolean) => (isNew ? post<CatalogEntry<Journey>>('/api/journeys', j) : put<CatalogEntry<Journey>>(`/api/journeys/${j.key}`, j)),
  duplicateJourney: (key: string) => post<CatalogEntry<Journey>>(`/api/journeys/${key}/duplicate`),
  setJourneyActive: (key: string, active: boolean) => post<CatalogEntry<Journey>>(`/api/journeys/${key}/active`, { active }),

  evaluations: () => request<Evaluation[]>('/api/evaluations'),
  evaluation: (id: string) => request<Evaluation>(`/api/evaluations/${id}`),
  preflight: (body: Record<string, unknown>) => post<Preflight>('/api/test-runs/preflight', body),
  startTestRun: (body: Record<string, unknown>) => post<Evaluation>('/api/test-runs', body),
  rerun: (id: string) => post<Evaluation>(`/api/evaluations/${id}/rerun`),
  cancelEvaluation: (id: string) => post<void>(`/api/evaluations/${id}/cancel`),
  replay: (runId: string) => request<Replay>(`/api/runs/${runId}/replay`),

  findings: (filters: Record<string, string | undefined>) => request<FindingListItem[]>(`/api/findings${qs(filters)}`),
  lookup: (id: string) => request<{ id: number; publicId: string; title: string }>(`/api/findings/lookup${qs({ id })}`),
  finding: (id: string) => request<FindingDetail>(`/api/findings/${id}`),
  review: (id: number, body: Record<string, unknown>) => post<FindingDetail>(`/api/findings/${id}/reviews`, body),
  classify: (id: number, body: { severity?: string; priority?: string; reason?: string; expectedVersion: number }) =>
    post<FindingDetail>(`/api/findings/${id}/classification`, body),
  exportToJira: (id: number, action = 'EXPORT') => post<FindingDetail>(`/api/findings/${id}/jira`, { action }),
  compare: (base: string, target: string) => request<Comparison>(`/api/comparisons${qs({ base, target })}`),

  users: () => request<AppUser[]>('/api/admin/users'),
  createUser: (u: Record<string, unknown>) => post<AppUser>('/api/admin/users', u),
  updateUser: (id: number, u: Record<string, unknown>) => put<AppUser>(`/api/admin/users/${id}`, u),
  diagnostics: () => request<{ status: string; checks: { name: string; status: string; detail: string }[]; ai: Record<string, unknown> }>('/api/admin/diagnostics'),
  jiraStatus: () => request<{ configured: boolean; deployment?: string; baseUrl?: string; projectKey?: string; issueType?: string }>('/api/admin/jira'),
  jiraTest: () => post<{ ok: boolean; message: string }>('/api/admin/jira/test'),
};

export const artifactUrl = (id: string) => `/api/artifacts/${id}`;
export const reportUrl = (evaluationId: string, format: 'pdf' | 'xlsx' | 'html') => `/api/evaluations/${evaluationId}/report?format=${format}`;
export const isEvaluationActive = (e: Evaluation) => ['QUEUED', 'RUNNING', 'ANALYZING'].includes(e.status);
export const TERMINAL_RUN: RunStatus[] = ['SUCCEEDED', 'ABANDONED', 'FAILED', 'ERROR', 'CANCELLED', 'TIMED_OUT'];
