/*
 * Session-only memory for the Assistant page (messages, form drafts). It survives navigation inside the tab and is
 * never written to storage.
 *
 * It is keyed by workspace identity, not just by mode, and personal entries are dropped when a personal workspace
 * unmounts (sign-out, or a different user signing in). Without that, the next person on the same browser tab would
 * see the previous user's conversation and drafts.
 */
const slots = new Map<string, object>();

export const DEMO_MEMORY_KEY = 'demo';

export function memoryKeyFor(mode: 'demo' | 'personal', userId?: string): string {
  return mode === 'personal' ? `personal-${userId ?? 'unknown'}` : DEMO_MEMORY_KEY;
}

/** Returns the slot for a key, creating it on first use. The caller mutates the returned object. */
export function assistantSlot<T extends object>(key: string, create: () => T): T {
  let slot = slots.get(key) as T | undefined;
  if (!slot) {
    slot = create();
    slots.set(key, slot);
  }
  return slot;
}

/** Forgets every personal conversation. The demo workspace's own memory is kept. */
export function clearPersonalAssistantMemory(): void {
  for (const key of [...slots.keys()]) {
    if (key !== DEMO_MEMORY_KEY) slots.delete(key);
  }
}

/** Forgets the demo workspace's conversation and drafts (used when the demo data is reset, so no draft refers to removed records). */
export function clearDemoAssistantMemory(): void {
  slots.delete(DEMO_MEMORY_KEY);
}

/** Number of stored slots (used by tests). */
export function assistantMemorySize(): number {
  return slots.size;
}
