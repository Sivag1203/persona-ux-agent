import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { api, type Finding } from '../api';
import { ErrorBox } from '../components';

const REVIEWER_KEY = 'uxagent.reviewer';

export function validateReview(decision: string, reviewer: string, comment: string, duplicateOf: string): string | null {
  if (!reviewer.trim()) return 'Enter your name so the decision is attributed.';
  if (decision === 'REJECT' && !comment.trim()) return 'Give a reason for rejecting this finding.';
  if (decision === 'REQUEST_REVISION' && !comment.trim()) return 'Describe what should be revised.';
  if (decision === 'MARK_DUPLICATE' && !/^\d+$/.test(duplicateOf.trim())) return 'Enter the numeric id of the finding this duplicates.';
  return null;
}

export function ReviewPanel({ finding }: { finding: Finding }) {
  const qc = useQueryClient();
  const [reviewer, setReviewer] = useState(() => localStorage.getItem(REVIEWER_KEY) ?? '');
  const [comment, setComment] = useState('');
  const [duplicateOf, setDuplicateOf] = useState('');
  const [description, setDescription] = useState(finding.description);
  const [fix, setFix] = useState(finding.suggestedFix);
  const [error, setError] = useState<string | null>(null);

  const mutation = useMutation({
    mutationFn: (decision: string) =>
      api.review(finding.id, {
        decision,
        reviewer: reviewer.trim(),
        comment: comment.trim() || undefined,
        expectedVersion: finding.version,
        duplicateOfId: decision === 'MARK_DUPLICATE' ? Number(duplicateOf) : undefined,
        revisedDescription: decision === 'REVISE' && description !== finding.description ? description : undefined,
        revisedSuggestedFix: decision === 'REVISE' && fix !== finding.suggestedFix ? fix : undefined,
      }),
    onSuccess: () => {
      setComment('');
      qc.invalidateQueries({ queryKey: ['finding', String(finding.id)] });
      qc.invalidateQueries({ queryKey: ['findings', finding.evaluationId] });
      qc.invalidateQueries({ queryKey: ['evaluation', finding.evaluationId] });
    },
  });

  const act = (decision: string) => {
    const problem = validateReview(decision, reviewer, comment, duplicateOf);
    setError(problem);
    if (problem) return;
    localStorage.setItem(REVIEWER_KEY, reviewer.trim());
    mutation.mutate(decision);
  };

  const open = finding.status === 'OPEN';
  return (
    <section className="panel review" aria-labelledby="review-h">
      <h2 id="review-h">Review</h2>
      <label className="field">
        Your name
        <input value={reviewer} onChange={(e) => setReviewer(e.target.value)} autoComplete="name" />
      </label>
      <label className="field">
        Comment {open ? '(required to reject or request a revision)' : ''}
        <textarea rows={3} value={comment} onChange={(e) => setComment(e.target.value)} />
      </label>
      {open && (
        <>
          <div className="button-row">
            <button className="btn btn-primary" onClick={() => act('ACCEPT')} disabled={mutation.isPending}>
              Accept
            </button>
            <button className="btn" onClick={() => act('REJECT')} disabled={mutation.isPending}>
              Reject
            </button>
            <button className="btn" onClick={() => act('REQUEST_REVISION')} disabled={mutation.isPending}>
              Request revision
            </button>
          </div>
          <div className="dup-row">
            <label className="field">
              Duplicate of finding id
              <input inputMode="numeric" value={duplicateOf} onChange={(e) => setDuplicateOf(e.target.value)} />
            </label>
            <button className="btn btn-small" onClick={() => act('MARK_DUPLICATE')} disabled={mutation.isPending}>
              Mark duplicate
            </button>
          </div>
        </>
      )}
      {finding.status === 'NEEDS_REVISION' && (
        <>
          <label className="field">
            Revised description
            <textarea rows={4} value={description} onChange={(e) => setDescription(e.target.value)} />
          </label>
          <label className="field">
            Revised suggested fix
            <textarea rows={3} value={fix} onChange={(e) => setFix(e.target.value)} />
          </label>
          <button className="btn btn-primary" onClick={() => act('REVISE')} disabled={mutation.isPending}>
            Save revision and reopen
          </button>
        </>
      )}
      {!open && finding.status !== 'NEEDS_REVISION' && (
        <button className="btn" onClick={() => act('REOPEN')} disabled={mutation.isPending}>
          Reopen
        </button>
      )}
      {error && (
        <p className="field-error" role="alert">
          {error}
        </p>
      )}
      {mutation.isError && <ErrorBox error={mutation.error} />}
      {mutation.isSuccess && (
        <p role="status" className="ok">
          Decision saved.
        </p>
      )}
    </section>
  );
}
