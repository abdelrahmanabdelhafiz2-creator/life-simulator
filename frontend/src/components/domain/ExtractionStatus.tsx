import { CircleAlert, CircleCheck, CircleHelp, Info, RotateCcw } from 'lucide-react';
import { Button, cn, TONE_TEXT } from '@/components/ui/core';
import { extractionLine, type ExtractionView } from '@/lib/decisionInput';

/**
 * What reading one chat message into the decision input did. A message that was not understood is called "not
 * synchronised yet" and offers a retry: nothing is ever described as saved when it was not.
 */
export function ExtractionStatus({ extraction, onRetry, retrying, className }: { extraction: ExtractionView | null; onRetry?: () => void; retrying?: boolean; className?: string }) {
  const line = extractionLine(extraction);
  if (!extraction || !line) return null;
  const Icon = line.tone === 'success' ? CircleCheck : line.tone === 'danger' || line.tone === 'warning' ? CircleAlert : Info;
  const hasDetails = extraction.summaries.length > 0 || extraction.notes.length > 0;
  return (
    <div className={cn('grid gap-1 text-2xs', className)} aria-live="polite">
      {(line.text || line.canRetry) && (
        <div className={cn('flex flex-wrap items-center justify-end gap-x-2 gap-y-1', TONE_TEXT[line.tone])}>
          <Icon className="size-3 shrink-0" aria-hidden />
          {line.text && <span>{line.text}</span>}
          {line.canRetry && onRetry && (
            <Button size="sm" variant="ghost" icon={RotateCcw} loading={retrying} onClick={onRetry} aria-label="Retry reading this message" className="h-6! px-2!">
              Retry
            </Button>
          )}
        </div>
      )}
      {line.decisionNote && (
        <p className="flex flex-wrap items-center justify-end gap-1.5 text-warning">
          <CircleHelp className="size-3 shrink-0" aria-hidden />
          <span>{line.decisionNote}. See “Decision inputs”.</span>
        </p>
      )}
      {hasDetails && (
        <details className="text-right text-ink-3">
          <summary className="cursor-pointer">{extraction.summaries.length > 0 ? 'What was recorded' : 'Notes'}</summary>
          <ul className="mt-1 grid gap-0.5 text-left">
            {extraction.summaries.map((s) => (
              <li key={`s-${s}`}>{s}</li>
            ))}
            {extraction.notes.map((s) => (
              <li key={`n-${s}`} className="text-ink-3">
                Note: {s}
              </li>
            ))}
          </ul>
        </details>
      )}
      {extraction.rejected.length > 0 && (
        <details className="text-right text-ink-3">
          <summary className="cursor-pointer">{extraction.rejected.length} not saved</summary>
          <ul className="mt-1 grid gap-0.5 text-left">
            {extraction.rejected.map((r) => (
              <li key={`r-${r}`}>not saved: {r}</li>
            ))}
          </ul>
        </details>
      )}
    </div>
  );
}
