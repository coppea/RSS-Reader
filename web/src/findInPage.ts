const SKIP_TAGS = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'MARK']);
const SKIP_CLASSES = ['video-facade', 'video-inline-player'];

function shouldSkipElement(el: Element): boolean {
  if (SKIP_TAGS.has(el.tagName.toUpperCase())) return true;
  for (const cls of SKIP_CLASSES) {
    if (el.classList?.contains(cls)) return true;
  }
  return false;
}

function collectTextNodes(root: Node, out: Text[]): void {
  const children = root.childNodes;
  for (let i = 0; i < children.length; i += 1) {
    const node = children[i];
    if (node.nodeType === 3) {
      out.push(node as Text);
    } else if (node.nodeType === 1) {
      if (!shouldSkipElement(node as Element)) {
        collectTextNodes(node, out);
      }
    }
  }
}

export function clearArticleHighlights(container: HTMLElement): void {
  const marks = Array.from(container.querySelectorAll('mark.article-find-mark'));
  if (marks.length === 0) return;

  const parentsToNormalize = new Set<Node>();
  const doc = container.ownerDocument ?? document;

  for (const mark of marks) {
    const parent = mark.parentNode;
    if (!parent) continue;
    parentsToNormalize.add(parent);
    parent.replaceChild(doc.createTextNode(mark.textContent ?? ''), mark);
  }

  for (const parent of parentsToNormalize) {
    parent.normalize?.();
  }
}

export function highlightArticleMatches(
  container: HTMLElement,
  rawQuery: string,
  maxMatches = 500
): HTMLElement[] {
  clearArticleHighlights(container);

  const query = rawQuery.trim();
  if (!query || maxMatches <= 0) return [];

  const lowerQuery = query.toLowerCase();
  const qLen = lowerQuery.length;
  const doc = container.ownerDocument ?? document;
  const textNodes: Text[] = [];
  collectTextNodes(container, textNodes);

  const marks: HTMLElement[] = [];

  for (const node of textNodes) {
    if (marks.length >= maxMatches) break;
    const text = node.nodeValue ?? '';
    if (!text) continue;

    const lowerText = text.toLowerCase();
    let idx = lowerText.indexOf(lowerQuery);
    if (idx === -1) continue;

    const parent = node.parentNode;
    if (!parent) continue;

    const frag = doc.createDocumentFragment();
    let cursor = 0;

    while (idx !== -1 && marks.length < maxMatches) {
      if (idx > cursor) {
        frag.appendChild(doc.createTextNode(text.slice(cursor, idx)));
      }
      const mark = doc.createElement('mark');
      mark.className = 'article-find-mark';
      mark.textContent = text.slice(idx, idx + qLen);
      frag.appendChild(mark);
      marks.push(mark);

      cursor = idx + qLen;
      idx = lowerText.indexOf(lowerQuery, cursor);
    }

    if (cursor < text.length) {
      frag.appendChild(doc.createTextNode(text.slice(cursor)));
    }

    parent.replaceChild(frag, node);
  }

  return marks;
}

export function setActiveMatch(marks: HTMLElement[], index: number): number {
  if (marks.length === 0) return -1;
  const len = marks.length;
  const wrapped = ((index % len) + len) % len;

  for (let i = 0; i < len; i += 1) {
    marks[i].classList.remove('is-active');
  }

  const active = marks[wrapped];
  active.classList.add('is-active');
  active.scrollIntoView?.({ block: 'center', behavior: 'smooth' });
  return wrapped;
}
