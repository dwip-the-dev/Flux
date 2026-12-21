/**
 * Returns [raw] only when it is a real http(s) URL, else '#'. Used for any
 * href sourced from a server/addon response: React does not block
 * `javascript:` URLs in href, so an unvalidated value is script execution.
 */
export function safeHref(raw: unknown): string {
  if (typeof raw !== 'string') return '#';
  try {
    const u = new URL(raw.trim());
    return u.protocol === 'http:' || u.protocol === 'https:' ? u.toString() : '#';
  } catch {
    return '#';
  }
}
