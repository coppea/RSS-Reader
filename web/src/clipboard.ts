export async function copyText(text: string): Promise<boolean> {
  if (!text) return false;

  if (
    typeof navigator !== 'undefined' &&
    navigator.clipboard &&
    typeof navigator.clipboard.writeText === 'function'
  ) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      // Fall through to execCommand fallback (permission denied / non-secure context).
    }
  }

  if (
    typeof document !== 'undefined' &&
    document.body &&
    typeof document.execCommand === 'function'
  ) {
    const textarea = document.createElement('textarea');
    textarea.value = text;
    textarea.setAttribute('readonly', '');
    textarea.style.position = 'fixed';
    textarea.style.left = '-9999px';
    textarea.style.top = '0';
    textarea.style.opacity = '0';
    document.body.appendChild(textarea);
    try {
      textarea.focus?.();
      textarea.select?.();
      textarea.setSelectionRange?.(0, text.length);
      return Boolean(document.execCommand('copy'));
    } catch {
      return false;
    } finally {
      textarea.remove();
    }
  }

  return false;
}

export async function shareOrCopy(opts: {
  title: string;
  url: string;
}): Promise<'shared' | 'cancelled' | 'copied' | 'failed'> {
  if (typeof navigator !== 'undefined' && typeof navigator.share === 'function') {
    try {
      await navigator.share({ title: opts.title, url: opts.url });
      return 'shared';
    } catch (err) {
      if ((err as { name?: string } | null)?.name === 'AbortError') {
        return 'cancelled';
      }
      // Fall through to copy fallback on non-cancellation failures.
    }
  }

  const ok = await copyText(opts.url);
  return ok ? 'copied' : 'failed';
}

export function openExternalUrl(url: string): boolean {
  if (!url || typeof window === 'undefined') return false;
  const win = window.open(url, '_blank');
  if (win) {
    try {
      win.opener = null;
    } catch {
      // Ignore cross-origin opener assignment errors.
    }
    return true;
  }
  return false;
}
