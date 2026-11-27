import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { CATEGORY, EVIDENCE_TIER, PRIORITY, REVIEW_STATUS, RUN_STATUS, SEVERITY, label } from './labels';

// ---------- icons (inline SVG, decorative) ----------
const paths: Record<string, string> = {
  plus: 'M12 5v14M5 12h14',
  sun: 'M12 4V2M12 22v-2M4 12H2M22 12h-2M5.6 5.6 4.2 4.2M19.8 19.8l-1.4-1.4M5.6 18.4l-1.4 1.4M19.8 4.2l-1.4 1.4M12 17a5 5 0 1 0 0-10 5 5 0 0 0 0 10z',
  moon: 'M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z',
  search: 'M11 19a8 8 0 1 1 0-16 8 8 0 0 1 0 16zM21 21l-4.3-4.3',
  download: 'M12 3v12M7 10l5 5 5-5M5 21h14',
  chevron: 'M6 9l6 6 6-6',
  logout: 'M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4M10 17l5-5-5-5M15 12H3',
  play: 'M7 4v16l13-8z',
  refresh: 'M21 12a9 9 0 1 1-3-6.7L21 8M21 3v5h-5',
  zoom: 'M11 19a8 8 0 1 1 0-16 8 8 0 0 1 0 16zM21 21l-4.3-4.3M11 8v6M8 11h6',
  external: 'M14 4h6v6M10 14 20 4M19 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1h5',
  user: 'M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0',
};

export function Icon({ name }: { name: keyof typeof paths | string }) {
  return (
    <svg className="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true" focusable="false">
      <path d={paths[name] ?? ''} />
    </svg>
  );
}

// ---------- badges ----------
export function Badge({ tone = 'neutral', children, title, className = '' }: { tone?: string; children: ReactNode; title?: string; className?: string }) {
  return (
    <span className={`badge tone-${tone} ${className}`} title={title}>
      {children}
    </span>
  );
}

export function SeverityBadge({ severity, overridden }: { severity: string; overridden?: boolean }) {
  return (
    <span className={`badge sev sev-${severity}`} title={SEVERITY[severity]?.help}>
      {label(SEVERITY, severity)}
      {overridden ? <span className="sr-only"> (set by reviewer)</span> : null}
      {overridden ? ' ✎' : ''}
    </span>
  );
}

export function PriorityBadge({ priority, overridden }: { priority: string; overridden?: boolean }) {
  return (
    <span className={`badge pri pri-${priority}`} title={`${priority}: ${PRIORITY[priority]?.help ?? ''}`}>
      {priority}
      {overridden ? <span className="sr-only"> (set by reviewer)</span> : null}
      {overridden ? ' ✎' : ''}
    </span>
  );
}

const statusTone: Record<string, string> = {
  OPEN: 'info', REOPENED: 'info', ACCEPTED: 'accent', REJECTED: 'neutral', NEEDS_REVISION: 'warn', DUPLICATE: 'neutral', FIXED: 'ok',
};
export function ReviewBadge({ status }: { status: string }) {
  return (
    <Badge tone={statusTone[status] ?? 'neutral'} title={REVIEW_STATUS[status]?.help}>
      {label(REVIEW_STATUS, status)}
    </Badge>
  );
}

const runTone: Record<string, string> = {
  QUEUED: 'neutral', RUNNING: 'info', ANALYZING: 'info', COMPLETED: 'ok', SUCCEEDED: 'ok', ABANDONED: 'warn', FAILED: 'bad', ERROR: 'bad',
  CANCELLED: 'neutral', TIMED_OUT: 'warn', INTERRUPTED: 'warn',
};
export function RunBadge({ status }: { status: string }) {
  return <Badge tone={runTone[status] ?? 'neutral'}>{RUN_STATUS[status] ?? status}</Badge>;
}

export function TierBadge({ tier }: { tier: string }) {
  return (
    <Badge tone={tier === 'AI' ? 'warn' : tier === 'MEASURED' ? 'ok' : 'neutral'} title={EVIDENCE_TIER[tier]?.help}>
      {label(EVIDENCE_TIER, tier)}
    </Badge>
  );
}

export function CategoryLabel({ category }: { category: string }) {
  return <>{CATEGORY[category] ?? category}</>;
}

// ---------- states ----------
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
    <div className="notice bad" role="alert">
      {message}
    </div>
  );
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="empty">
      <h3>{title}</h3>
      {children}
    </div>
  );
}

export function Progress({ value, label: text }: { value: number; label: string }) {
  return (
    <div className="progress" role="progressbar" aria-valuenow={value} aria-valuemin={0} aria-valuemax={100} aria-label={text}>
      <div style={{ width: `${value}%` }} />
    </div>
  );
}

export function PageHead({ title, lead, crumbs, actions }: { title: ReactNode; lead?: ReactNode; crumbs?: ReactNode; actions?: ReactNode }) {
  return (
    <div className="page-head">
      <div>
        {crumbs && <nav className="crumbs" aria-label="Breadcrumb">{crumbs}</nav>}
        <h1>{title}</h1>
        {lead && <p className="lead">{lead}</p>}
      </div>
      {actions && <div className="row">{actions}</div>}
    </div>
  );
}

// ---------- dropdown menu (keyboard: Enter/Space/ArrowDown opens, Escape closes) ----------
export function Menu({ label: text, icon, children, buttonClass = 'btn' }: { label: string; icon?: string; children: ReactNode; buttonClass?: string }) {
  const [open, setOpen] = useState(false);
  const ref = useRef<HTMLDivElement>(null);
  const id = useId();
  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => {
      if (ref.current && !ref.current.contains(e.target as Node)) setOpen(false);
    };
    const esc = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setOpen(false);
        ref.current?.querySelector<HTMLButtonElement>('button')?.focus();
      }
    };
    document.addEventListener('mousedown', close);
    document.addEventListener('keydown', esc);
    ref.current?.querySelector<HTMLElement>('.menu-list a, .menu-list button')?.focus();
    return () => {
      document.removeEventListener('mousedown', close);
      document.removeEventListener('keydown', esc);
    };
  }, [open]);
  return (
    <div className="menu" ref={ref}>
      <button type="button" className={buttonClass} aria-haspopup="true" aria-expanded={open} aria-controls={id} onClick={() => setOpen((o) => !o)}>
        {icon && <Icon name={icon} />}
        {text}
        <Icon name="chevron" />
      </button>
      {open && (
        <div className="menu-list" id={id} onClick={() => setOpen(false)}>
          {children}
        </div>
      )}
    </div>
  );
}

// ---------- theme ----------
export function ThemeToggle() {
  const [theme, setTheme] = useState(() => document.documentElement.getAttribute('data-theme') ?? 'light');
  const next = theme === 'dark' ? 'light' : 'dark';
  const toggle = () => {
    document.documentElement.setAttribute('data-theme', next);
    try {
      localStorage.setItem('uxagent.theme', next);
    } catch {
      // storage unavailable: theme still applies for this page
    }
    setTheme(next);
  };
  return (
    <button type="button" className="btn btn-ghost icon-btn" onClick={toggle} aria-label={`Switch to ${next} theme`} title={`Switch to ${next} theme`}>
      <Icon name={theme === 'dark' ? 'sun' : 'moon'} />
    </button>
  );
}
