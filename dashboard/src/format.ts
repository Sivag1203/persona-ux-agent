// Small pure helpers (unit-tested).

export function formatDate(iso: string | null | undefined): string {
  if (!iso) return '—';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? '—' : d.toLocaleString();
}

export function duration(start: string | null, end: string | null): string {
  if (!start) return '—';
  const ms = (end ? new Date(end) : new Date()).getTime() - new Date(start).getTime();
  if (ms < 0 || Number.isNaN(ms)) return '—';
  const s = Math.round(ms / 1000);
  return s < 60 ? `${s}s` : `${Math.floor(s / 60)}m ${s % 60}s`;
}

const SEVERITY_ORDER: Record<string, number> = { CRITICAL: 0, HIGH: 1, MEDIUM: 2, LOW: 3 };

export function severityRank(severity: string): number {
  return SEVERITY_ORDER[severity] ?? 9;
}

/** Human label for who chose an action. Keeps AI and non-AI decisions clearly apart. */
export function decisionLabel(source: string): string {
  switch (source) {
    case 'AI':
      return 'AI choice (validated)';
    case 'SCRIPTED':
      return 'Scripted rule';
    case 'SCRIPTED_FALLBACK':
      return 'Scripted fallback (AI unavailable)';
    case 'RULE':
      return 'Persona rule';
    case 'SYSTEM':
      return 'System';
    default:
      return source;
  }
}

export function tierLabel(tier: string): string {
  switch (tier) {
    case 'MEASURED':
      return 'Measured';
    case 'HEURISTIC':
      return 'Heuristic';
    case 'AI':
      return 'AI inference';
    default:
      return tier;
  }
}

export function personaName(key: string, personas: { key: string; name: string }[] | undefined): string {
  const p = personas?.find((x) => x.key === key);
  return p ? `${p.name} (${key})` : key;
}

export function percent(n: number, total: number): number {
  if (!total) return 0;
  return Math.max(0, Math.min(100, Math.round((n / total) * 100)));
}
