import { useRef, useState } from 'react';
import { artifactUrl, type Annotation } from './api';
import { Icon } from './components';

/** Converts a box in image CSS coordinates to percentage offsets, clamped to the image. Returns null if fully outside. */
export function boxStyle(box: { x: number; y: number; w: number; h: number }, width: number, height: number) {
  if (width <= 0 || height <= 0) return null;
  const x0 = Math.max(0, box.x);
  const y0 = Math.max(0, box.y);
  const x1 = Math.min(width, box.x + box.w);
  const y1 = Math.min(height, box.y + box.h);
  if (x1 <= x0 || y1 <= y0) return null;
  return { left: `${(x0 / width) * 100}%`, top: `${(y0 / height) * 100}%`, width: `${((x1 - x0) / width) * 100}%`, height: `${((y1 - y0) / height) * 100}%` };
}

function Shot({ annotation, showHighlight, alt, small }: { annotation: Annotation; showHighlight: boolean; alt: string; small?: boolean }) {
  if (!annotation.imageArtifactId) return <p className="muted">No screenshot was recorded for this evidence.</p>;
  const visible = annotation.boxes.map((b) => ({ b, style: boxStyle(b, annotation.imageWidth, annotation.imageHeight) })).filter((x) => x.style);
  return (
    <div className={`shot ${small ? 'shot-small' : ''}`}>
      <img src={artifactUrl(annotation.imageArtifactId)} alt={alt} loading="lazy" />
      {showHighlight &&
        visible.map(({ b, style }, i) => (
          <div key={i} className="hl" style={style!} aria-hidden="true">
            {i === 0 && b.label ? <span className="hl-label">{b.label}</span> : null}
          </div>
        ))}
    </div>
  );
}

export function EvidenceViewer({ annotation, caption, stepLabel }: { annotation: Annotation; caption: string | null; stepLabel: string }) {
  const [highlight, setHighlight] = useState(true);
  const dialog = useRef<HTMLDialogElement>(null);
  const outside = annotation.pinpointed && annotation.boxes.every((b) => !boxStyle(b, annotation.imageWidth, annotation.imageHeight));
  const alt = `Screenshot for ${stepLabel}${annotation.pinpointed && highlight ? ', with the affected area outlined' : ''}`;
  return (
    <div>
      <Shot annotation={annotation} showHighlight={highlight} alt={alt} small />
      <div className="row" style={{ marginTop: 8 }}>
        {annotation.pinpointed && (
          <button type="button" className="btn btn-sm" aria-pressed={!highlight} onClick={() => setHighlight((h) => !h)}>
            {highlight ? 'Show original screenshot' : 'Show highlight'}
          </button>
        )}
        {annotation.imageArtifactId && (
          <button type="button" className="btn btn-sm" onClick={() => dialog.current?.showModal()}>
            <Icon name="zoom" /> Enlarge
          </button>
        )}
        {annotation.imageArtifactId && (
          <a className="btn btn-sm btn-ghost" href={artifactUrl(annotation.imageArtifactId)} target="_blank" rel="noreferrer">
            <Icon name="external" /> Open image
          </a>
        )}
      </div>
      <p className="small muted" style={{ marginTop: 6 }}>
        {annotation.pinpointed ? (outside ? 'The affected element is outside the captured area of this screenshot.' : annotation.note) : annotation.note}
      </p>
      <dialog ref={dialog} aria-label={`Enlarged screenshot: ${stepLabel}`} onClick={(e) => e.target === dialog.current && dialog.current?.close()}>
        <div className="dialog-head">
          <strong>{stepLabel}</strong>
          <div className="row">
            {annotation.pinpointed && (
              <button type="button" className="btn btn-sm" aria-pressed={!highlight} onClick={() => setHighlight((h) => !h)}>
                {highlight ? 'Show original' : 'Show highlight'}
              </button>
            )}
            <button type="button" className="btn btn-sm" onClick={() => dialog.current?.close()}>
              Close
            </button>
          </div>
        </div>
        <div className="dialog-body">
          {caption && <p>{caption}</p>}
          <Shot annotation={annotation} showHighlight={highlight} alt={alt} />
        </div>
      </dialog>
    </div>
  );
}
