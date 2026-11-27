// Typed client for the backend REST API (/api). Mirrors the Java records.

export type RunStatus = 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'ABANDONED' | 'FAILED' | 'ERROR' | 'CANCELLED' | 'TIMED_OUT';

export interface Check { name: string; status: string; detail: string }
export interface SystemStatus {
  status: string;
  checks: Check[];
  ai: { defaultMode: string; configured: boolean; actionModel: string; explainModel: string; callsPerRun: number;
    callsPerDay: number; callsToday: number; remainingToday: number; lastError: string | null };
}

export interface Target { id: number; appName: string; versionLabel: string; baseUrl: string; allowedOrigins: string[]; syntheticContent: boolean }

export interface Persona {
  key: string; version: number; name: string; title: string; summary: string; goal: string; context: string;
  browser: { viewportWidth: number; viewportHeight: number; deviceScaleFactor: number; reducedMotion: string; forcedColors: string; locale: string; zoomDescription: string };
  input: { keyboardOnly: boolean };
  behaviour: Record<string, number | boolean | string>;
  traits: string[]; likelyFailures: string[]; frictionSignals: string[]; simulationLimits: string[];
}

export interface Journey {
  key: string; version: number; name: string; goal: string; description: string; startPath: string; primary: boolean;
  milestones: { id: string; name: string }[];
  essentialData: string[];
}

export interface Run {
  id: string; evaluationId: string; personaKey: string; personaVersion: number; journeyKey: string; journeyVersion: number;
  status: RunStatus; outcomeDetail: string | null; highestMilestone: number; milestonesTotal: number; stepCount: number;
  llmCalls: number; aiFallbacks: number; tokensIn: number; tokensOut: number; errorCode: string | null; errorMessage: string | null;
  createdAt: string; startedAt: string | null; finishedAt: string | null;
}

export interface Evaluation {
  id: string; status: string; mode: string; target: Target | null; journeyKeys: string[]; personaKeys: string[];
  findingsStatus: string; findingsMessage: string | null; cancelRequested: boolean; createdAt: string; startedAt: string | null;
  finishedAt: string | null; config: Record<string, unknown>; runs: Run[]; findingCounts: Record<string, number>;
}

export interface Step {
  id: number; runId: string; seq: number; startedAt: string; durationMs: number; url: string | null; pageKey: string | null;
  actionType: string; actionArgs: Record<string, unknown>; decisionSource: string; rationale: string | null;
  rationaleSource: string | null; outcome: string; outcomeDetail: string | null; signals: Record<string, unknown>;
  screenshotArtifactId: string | null;
}

export interface Observation {
  id: number; runId: string; stepSeq: number | null; type: string; tier: string; pageKey: string | null;
  targetDescriptor: string | null; summary: string; data: Record<string, unknown>; artifactId: string | null; createdAt: string;
}

export interface RunDetail {
  run: Run; persona: Persona; journey: Journey; steps: Step[]; observations: Observation[]; evaluationMode?: string; target?: Target;
}

export interface Finding {
  id: number; publicId: string; evaluationId: string; fingerprint: string; journeyKey: string; pageKey: string | null;
  title: string; category: string; ruleId: string; wcagRefs: string[]; description: string; userImpact: string;
  suggestedFix: string; textSource: string; aiExplanation: Record<string, unknown> | null; severity: string;
  priorityScore: number; scoreBreakdown: Record<string, unknown>; confidence: number; evidenceTier: string;
  personasAffected: string[]; occurrences: number; status: string; duplicateOfId: number | null; revision: number;
  version: number; createdAt: string; updatedAt: string;
}

export interface Evidence {
  observationId: number; runId: string; personaKey: string; stepSeq: number | null; type: string; tier: string;
  pageKey: string | null; summary: string; data: Record<string, unknown>; artifactId: string | null; screenshotArtifactId: string | null;
}

export interface ReviewEvent { id: number; findingId: number; action: string; fromStatus: string; toStatus: string; reviewer: string; comment: string | null; createdAt: string }

export interface FindingDetail { finding: Finding; evidence: Evidence[]; reviews: ReviewEvent[]; duplicateOf?: { id: number; publicId: string; title: string } }

export interface ComparisonItem { status: string; fingerprint: string; ruleId: string; title: string; severity: string; journeyKey: string; pages: string[]; base: Finding | null; target: Finding | null }
export interface Comparison { counts: Record<string, number>; items: ComparisonItem[]; note: string; journeys: string[] }

export interface ReviewRequest {
  decision: string; reviewer: string; comment?: string; expectedVersion: number; duplicateOfId?: number;
  revisedDescription?: string; revisedSuggestedFix?: string;
}

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const res = await fetch(path, { headers: { 'Content-Type': 'application/json', Accept: 'application/json' }, ...init });
  if (!res.ok) {
    let message = `${res.status} ${res.statusText}`;
    try {
      const body = await res.json();
      message = body.detail || body.message || message;
    } catch {
      // body was not JSON
    }
    throw new ApiError(res.status, message);
  }
  if (res.status === 202 || res.status === 204) {
    const text = await res.text();
    return (text ? JSON.parse(text) : undefined) as T;
  }
  return res.json() as Promise<T>;
}

export const api = {
  status: () => request<SystemStatus>('/api/system/status'),
  targets: () => request<Target[]>('/api/targets'),
  personas: () => request<Persona[]>('/api/personas'),
  journeys: () => request<Journey[]>('/api/journeys'),
  evaluations: () => request<Evaluation[]>('/api/evaluations'),
  evaluation: (id: string) => request<Evaluation>(`/api/evaluations/${id}`),
  createEvaluation: (body: { targetId: number; journeyKeys: string[]; personaKeys: string[]; mode: string }) =>
    request<Evaluation>('/api/evaluations', { method: 'POST', body: JSON.stringify(body) }),
  cancelEvaluation: (id: string) => request<void>(`/api/evaluations/${id}/cancel`, { method: 'POST' }),
  run: (id: string) => request<RunDetail>(`/api/runs/${id}`),
  findings: (evaluationId: string, filters: Record<string, string>) => {
    const q = new URLSearchParams(Object.entries(filters).filter(([, v]) => v)).toString();
    return request<Finding[]>(`/api/evaluations/${evaluationId}/findings${q ? `?${q}` : ''}`);
  },
  finding: (id: number) => request<FindingDetail>(`/api/findings/${id}`),
  review: (id: number, body: ReviewRequest) =>
    request<FindingDetail>(`/api/findings/${id}/reviews`, { method: 'POST', body: JSON.stringify(body) }),
  compare: (base: string, target: string) => request<Comparison>(`/api/comparisons?base=${base}&target=${target}`),
};

export const artifactUrl = (id: string) => `/api/artifacts/${id}`;
export const reportUrl = (evaluationId: string, format: 'html' | 'json') => `/api/evaluations/${evaluationId}/report?format=${format}`;

export const TERMINAL_RUN: RunStatus[] = ['SUCCEEDED', 'ABANDONED', 'FAILED', 'ERROR', 'CANCELLED', 'TIMED_OUT'];
export const isEvaluationActive = (e: Evaluation) => ['QUEUED', 'RUNNING', 'ANALYZING'].includes(e.status);
