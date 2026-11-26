/** True when a request was cancelled through its AbortSignal. Cancelled requests are not errors to show. */
export function isAbortError(error: unknown) {
  return typeof error === 'object' && error !== null && (error as { name?: string }).name === 'AbortError';
}
