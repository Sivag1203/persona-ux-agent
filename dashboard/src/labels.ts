// Tester-facing vocabulary. Internal API values stay unchanged; the UI shows these labels.

export const REVIEW_STATUS: Record<string, { label: string; help: string }> = {
  OPEN: { label: 'Needs review', help: 'Detected and waiting for a reviewer decision.' },
  REOPENED: { label: 'Reopened', help: 'Reviewed before and opened again; needs a new decision.' },
  ACCEPTED: { label: 'Accepted', help: 'Confirmed as a real issue. Not yet fixed.' },
  REJECTED: { label: 'Rejected', help: 'Not a real issue (false positive or not applicable).' },
  NEEDS_REVISION: { label: 'Needs revision', help: 'The description or expected behaviour needs rewording before a decision.' },
  DUPLICATE: { label: 'Duplicate', help: 'Same problem as another issue in this test run.' },
  FIXED: { label: 'Fixed', help: 'The team verified that the problem is resolved.' },
};

export const SEVERITY: Record<string, { label: string; help: string }> = {
  CRITICAL: { label: 'Critical', help: 'Prevents users from completing the task.' },
  HIGH: { label: 'High', help: 'Seriously hinders the task or excludes some users.' },
  MEDIUM: { label: 'Medium', help: 'Causes noticeable friction or confusion.' },
  LOW: { label: 'Low', help: 'Minor problem or improvement.' },
};

export const PRIORITY: Record<string, { label: string; help: string }> = {
  P0: { label: 'P0', help: 'Immediate attention' },
  P1: { label: 'P1', help: 'Fix as soon as possible' },
  P2: { label: 'P2', help: 'Fix in the normal development cycle' },
  P3: { label: 'P3', help: 'Low urgency or improvement' },
};

export const RUN_STATUS: Record<string, string> = {
  QUEUED: 'Queued',
  RUNNING: 'Running',
  ANALYZING: 'Analysing results',
  COMPLETED: 'Completed',
  SUCCEEDED: 'Completed',
  ABANDONED: 'Journey not completed',
  FAILED: 'Failed',
  ERROR: 'Failed',
  CANCELLED: 'Cancelled',
  TIMED_OUT: 'Timed out',
  INTERRUPTED: 'Interrupted',
};

export const STEP_RESULT: Record<string, { label: string; tone: string }> = {
  PASSED: { label: 'Passed', tone: 'ok' },
  NO_RESPONSE: { label: 'No response', tone: 'warn' },
  FAILED: { label: 'Failed', tone: 'bad' },
  BLOCKED: { label: 'Blocked by safety rules', tone: 'warn' },
  JOURNEY_STOPPED: { label: 'Journey stopped', tone: 'bad' },
  COMPLETED: { label: 'Completed', tone: 'ok' },
  CANCELLED: { label: 'Cancelled', tone: 'neutral' },
};

export const EVIDENCE_TIER: Record<string, { label: string; help: string }> = {
  MEASURED: { label: 'Measured', help: 'Recorded directly in the browser or by an automated check.' },
  HEURISTIC: { label: 'Rule-based', help: 'Derived by a documented rule from recorded facts; can be a false positive.' },
  AI: { label: 'AI suggestion', help: 'Interpretation by the AI assistant. Not a measurement.' },
};

export const CATEGORY: Record<string, string> = {
  ACCESSIBILITY: 'Accessibility',
  FRICTION: 'Usability friction',
  CONTENT: 'Content & wording',
  TRUST: 'Trust',
};

export const JIRA_STATUS: Record<string, string> = {
  NOT_EXPORTED: 'Not exported',
  PENDING: 'Exporting',
  LINKED: 'Exported',
  REUSED: 'Existing issue linked',
  FAILED: 'Export failed',
  NEEDS_RECONCILIATION: 'Needs reconciliation',
  INVALID_LINK: 'Linked issue not found',
};

export const MODE: Record<string, string> = {
  scripted: 'Deterministic (no AI)',
  'ai-guided': 'AI-assisted',
};

export function label(map: Record<string, { label: string } | string>, key: string | null | undefined): string {
  if (!key) return '—';
  const v = map[key];
  if (!v) return key.replaceAll('_', ' ').toLowerCase().replace(/^\w/, (c) => c.toUpperCase());
  return typeof v === 'string' ? v : v.label;
}
