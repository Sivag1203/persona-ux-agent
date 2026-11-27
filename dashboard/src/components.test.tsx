import { describe, expect, it } from 'vitest';
import { render, screen } from '@testing-library/react';
import { ErrorBox, PriorityBadge, Progress, ReviewBadge, SeverityBadge, TierBadge } from './components';
import { EvidenceViewer } from './EvidenceViewer';

describe('components', () => {
  it('renders an accessible progress bar', () => {
    render(<Progress value={50} label="Checkpoints reached: 2 of 4" />);
    expect(screen.getByRole('progressbar', { name: 'Checkpoints reached: 2 of 4' })).toHaveAttribute('aria-valuenow', '50');
  });

  it('announces errors as alerts', () => {
    render(<ErrorBox error={new Error('backend down')} />);
    expect(screen.getByRole('alert')).toHaveTextContent('backend down');
  });

  it('labels AI evidence and reviewer overrides', () => {
    render(
      <>
        <TierBadge tier="AI" />
        <SeverityBadge severity="HIGH" overridden />
        <PriorityBadge priority="P1" />
        <ReviewBadge status="OPEN" />
      </>,
    );
    expect(screen.getByText('AI suggestion')).toBeInTheDocument();
    expect(screen.getByText(/set by reviewer/)).toBeInTheDocument();
    expect(screen.getByText('Needs review')).toBeInTheDocument();
  });

  it('draws highlights only when the location was measured, and says so otherwise', () => {
    const { rerender } = render(
      <EvidenceViewer stepLabel="step 3" caption="Low contrast" annotation={{ imageArtifactId: 'a1', space: 'viewport', imageWidth: 1000, imageHeight: 500,
        boxes: [{ x: 10, y: 10, w: 100, h: 40 }], pinpointed: true, note: 'Measured position.' }} />,
    );
    expect(document.querySelectorAll('.shot-small .hl')).toHaveLength(1);
    expect(screen.getByRole('button', { name: 'Show original screenshot' })).toBeInTheDocument();
    rerender(
      <EvidenceViewer stepLabel="step 3" caption="x" annotation={{ imageArtifactId: 'a1', space: null, imageWidth: 0, imageHeight: 0, boxes: [], pinpointed: false,
        note: 'The affected area could not be pinpointed for this observation.' }} />,
    );
    expect(document.querySelectorAll('.hl')).toHaveLength(0);
    expect(screen.getByText(/could not be pinpointed/)).toBeInTheDocument();
  });
});
