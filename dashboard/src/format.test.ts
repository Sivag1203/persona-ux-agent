import { describe, expect, it } from 'vitest';
import { decisionLabel, duration, percent, personaName, severityRank, tierLabel } from './format';
import { validateReview } from './pages/ReviewPanel';

describe('format helpers', () => {
  it('orders severities from critical to low', () => {
    expect(['LOW', 'CRITICAL', 'MEDIUM', 'HIGH'].sort((a, b) => severityRank(a) - severityRank(b))).toEqual(['CRITICAL', 'HIGH', 'MEDIUM', 'LOW']);
  });

  it('labels AI and fallback decisions distinctly', () => {
    expect(decisionLabel('AI')).toContain('AI');
    expect(decisionLabel('SCRIPTED_FALLBACK')).toContain('fallback');
    expect(decisionLabel('SCRIPTED')).not.toContain('AI');
  });

  it('labels AI evidence as inference', () => {
    expect(tierLabel('AI')).toBe('AI inference');
    expect(tierLabel('MEASURED')).toBe('Measured');
  });

  it('computes bounded percentages', () => {
    expect(percent(3, 4)).toBe(75);
    expect(percent(5, 4)).toBe(100);
    expect(percent(1, 0)).toBe(0);
  });

  it('formats durations', () => {
    expect(duration('2026-01-01T00:00:00Z', '2026-01-01T00:01:05Z')).toBe('1m 5s');
    expect(duration(null, null)).toBe('—');
  });

  it('shows persona names when known', () => {
    expect(personaName('a', [{ key: 'a', name: 'Maya' }])).toBe('Maya (a)');
    expect(personaName('b', [])).toBe('b');
  });
});

describe('review validation', () => {
  it('requires a reviewer name', () => {
    expect(validateReview('ACCEPT', ' ', '', '')).toMatch(/name/);
  });
  it('requires a reason to reject', () => {
    expect(validateReview('REJECT', 'Lee', '', '')).toMatch(/reason/);
    expect(validateReview('REJECT', 'Lee', 'false positive', '')).toBeNull();
  });
  it('requires a numeric duplicate id', () => {
    expect(validateReview('MARK_DUPLICATE', 'Lee', '', 'abc')).toMatch(/numeric/);
    expect(validateReview('MARK_DUPLICATE', 'Lee', '', '12')).toBeNull();
  });
});
