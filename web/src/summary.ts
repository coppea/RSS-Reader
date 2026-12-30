export type SummaryBlock =
  | { type: 'heading'; text: string }
  | { type: 'para'; text: string }
  | { type: 'list'; items: string[] };

export function parseSummaryBlocks(text: string): SummaryBlock[] {
  const lines = text.split(/\r?\n/);
  const blocks: SummaryBlock[] = [];
  let bullets: string[] = [];

  const flushBullets = () => {
    if (bullets.length === 0) return;
    blocks.push({ type: 'list', items: bullets });
    bullets = [];
  };

  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line) {
      flushBullets();
      continue;
    }
    const bulletMatch = line.match(/^[-*•]\s+(.+)/);
    if (bulletMatch) {
      bullets.push(bulletMatch[1]);
      continue;
    }
    flushBullets();
    if (line.startsWith('#')) {
      const headingText = line.replace(/^#{1,6}\s*/, '');
      blocks.push({ type: 'heading', text: headingText });
    } else {
      blocks.push({ type: 'para', text: line });
    }
  }
  flushBullets();
  return blocks;
}

export interface SummaryCacheDecision {
  mode: 'cached' | 'auto' | 'idle';
  shouldExpand: boolean;
}

export function resolveSummaryCacheDecision(opts: {
  cachedMarkdown?: string | null;
  autoSummary: boolean;
  skipAi: boolean;
}): SummaryCacheDecision {
  if (opts.cachedMarkdown && opts.cachedMarkdown.trim().length > 0) {
    return { mode: 'cached', shouldExpand: true };
  }
  if (!opts.skipAi && opts.autoSummary) {
    return { mode: 'auto', shouldExpand: true };
  }
  return { mode: 'idle', shouldExpand: false };
}
