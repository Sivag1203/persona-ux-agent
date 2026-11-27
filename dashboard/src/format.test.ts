import { describe, expect, it } from 'vitest';
import { duration, percent, personaName, severityRank } from './format';
import { REVIEW_STATUS, label, PRIORITY, SEVERITY } from './labels';
import { boxStyle } from './EvidenceViewer';

describe('format helpers', () => {
  it('orders severities from critical to low', () => {
    expect(['LOW', 'CRITICAL', 'MEDIUM', 'HIGH'].sort((a, b) => severityRank(a) - severityRank(b))).toEqual(['CRITICAL', 'HIGH', 'MEDIUM', 'LOW']);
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
  });
});

describe('QA vocabulary', () => {
  it('maps internal review states to tester language', () => {
    expect(label(REVIEW_STATUS, 'OPEN')).toBe('Needs review');
    expect(label(REVIEW_STATUS, 'FIXED')).toBe('Fixed');
    expect(REVIEW_STATUS.ACCEPTED.help).toContain('Not yet fixed');
  });
  it('defines every severity and priority level', () => {
    expect(Object.keys(SEVERITY)).toEqual(['CRITICAL', 'HIGH', 'MEDIUM', 'LOW']);
    expect(Object.keys(PRIORITY)).toEqual(['P0', 'P1', 'P2', 'P3']);
    expect(PRIORITY.P0.help).toBe('Immediate attention');
  });
  it('falls back to readable text for unknown values', () => {
    expect(label(REVIEW_STATUS, 'SOME_NEW_STATE')).toBe('Some new state');
    expect(label(REVIEW_STATUS, null)).toBe('—');
  });
});

describe('evidence highlight geometry', () => {
  it('converts boxes to percentages of the image', () => {
    expect(boxStyle({ x: 100, y: 50, w: 200, h: 100 }, 1000, 500)).toEqual({ left: '10%', top: '10%', width: '20%', height: '20%' });
  });
  it('clamps boxes that extend past the image edge', () => {
    expect(boxStyle({ x: 900, y: 0, w: 300, h: 50 }, 1000, 500)).toEqual({ left: '90%', top: '0%', width: '10%', height: '10%' });
  });
  it('returns nothing for boxes entirely outside the captured area (no fabricated highlight)', () => {
    expect(boxStyle({ x: 10, y: 900, w: 50, h: 20 }, 1000, 500)).toBeNull();
    expect(boxStyle({ x: 10, y: 10, w: 50, h: 20 }, 0, 0)).toBeNull();
  });
});
