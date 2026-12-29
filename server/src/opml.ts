import { XMLParser } from 'fast-xml-parser';

export interface ParsedOpmlFeed {
  url: string;
  siteUrl: string;
  title: string;
  groupName: string;
}

const parser = new XMLParser({
  ignoreAttributes: false,
  attributeNamePrefix: '@_',
  parseTagValue: false,
  trimValues: true
});

function asArray<T>(v: T | T[] | undefined | null): T[] {
  if (v == null) return [];
  return Array.isArray(v) ? v : [v];
}

export function parseOpml(xmlText: string): ParsedOpmlFeed[] {
  const doc = parser.parse(xmlText) as Record<string, unknown>;
  const opml = doc.opml as Record<string, unknown> | undefined;
  const body = opml?.body as Record<string, unknown> | undefined;
  if (!body) {
    throw new Error('Invalid OPML document: missing <body>');
  }

  const results: ParsedOpmlFeed[] = [];
  const seen = new Set<string>();

  function walk(node: unknown, currentGroup: string): void {
    for (const raw of asArray(node)) {
      if (!raw || typeof raw !== 'object') continue;
      const obj = raw as Record<string, unknown>;
      const xmlUrl = String(obj['@_xmlUrl'] ?? obj['@_xmlurl'] ?? '').trim();
      const label = String(obj['@_title'] ?? obj['@_text'] ?? '').trim();

      if (xmlUrl) {
        if (!seen.has(xmlUrl)) {
          seen.add(xmlUrl);
          const htmlUrl = String(obj['@_htmlUrl'] ?? obj['@_htmlurl'] ?? '').trim();
          let fallbackTitle = label;
          if (!fallbackTitle) {
            try {
              fallbackTitle = new URL(xmlUrl).hostname;
            } catch {
              fallbackTitle = xmlUrl;
            }
          }
          results.push({
            url: xmlUrl,
            siteUrl: htmlUrl,
            title: fallbackTitle,
            groupName: currentGroup || '默认'
          });
        }
      } else if (obj.outline) {
        walk(obj.outline, label || currentGroup || '默认');
      }
    }
  }

  walk(body.outline, '默认');
  return results;
}
