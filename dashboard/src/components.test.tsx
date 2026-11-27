import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import { ErrorBox, Progress, SourceBadge, TierBadge } from './components';

describe('components', () => {
  it('renders an accessible progress bar', () => {
    render(<Progress value={50} label="Milestones reached: 2 of 4" />);
    const bar = screen.getByRole('progressbar', { name: 'Milestones reached: 2 of 4' });
    expect(bar).toHaveAttribute('aria-valuenow', '50');
  });

  it('announces errors as alerts', () => {
    render(<ErrorBox error={new Error('backend down')} />);
    expect(screen.getByRole('alert')).toHaveTextContent('backend down');
  });

  it('marks AI evidence and AI decisions visibly', () => {
    render(
      <>
        <TierBadge tier="AI" confidence={0.45} />
        <SourceBadge source="SCRIPTED_FALLBACK" />
      </>,
    );
    expect(screen.getByText(/AI inference · 0.45/)).toBeInTheDocument();
    expect(screen.getByText(/Scripted fallback/)).toBeInTheDocument();
  });
});
