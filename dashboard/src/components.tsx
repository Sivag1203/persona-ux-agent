import type { ReactNode } from 'react';
import { decisionLabel, tierLabel } from './format';

export function Badge({ kind, children, title }: { kind: string; children: ReactNode; title?: string }) {
  return (
    <span className={`badge badge-${kind.toLowerCase()}`} title={title}>
      {children}
    </span>
  );
}

export function StatusBadge({ status }: { status: string }) {
  return <Badge kind={`status-${status}`}>{status.replace('_', ' ')}</Badge>;
}

export function SeverityBadge({ severity }: { severity: string }) {
  return <Badge kind={`sev-${severity}`}>{severity}</Badge>;
}

export function TierBadge({ tier, confidence }: { tier: string; confidence?: number }) {
  return (
    <Badge kind={`tier-${tier}`} title="Evidence tier: Measured = browser fact or scanner output; Heuristic = rule over measured facts; AI = model inference">
      {tierLabel(tier)}
      {confidence !== undefined ? ` · ${confidence.toFixed(2)}` : ''}
    </Badge>
  );
}

export function SourceBadge({ source }: { source: string }) {
  return <Badge kind={`src-${source}`}>{decisionLabel(source)}</Badge>;
}

export function Loading({ what = 'Loading' }: { what?: string }) {
  return (
    <p className="muted" role="status">
      {what}…
    </p>
  );
}

export function ErrorBox({ error }: { error: unknown }) {
  const message = error instanceof Error ? error.message : String(error);
  return (
    <div className="error-box" role="alert">
      <strong>Something went wrong.</strong> {message}
    </div>
  );
}

export function Empty({ children }: { children: ReactNode }) {
  return <div className="empty">{children}</div>;
}

export function Progress({ value, label }: { value: number; label: string }) {
  return (
    <div className="progress" role="progressbar" aria-valuenow={value} aria-valuemin={0} aria-valuemax={100} aria-label={label}>
      <div className="progress-bar" style={{ width: `${value}%` }} />
    </div>
  );
}
