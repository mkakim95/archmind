/**
 * Where to land after signing in.
 *
 * <p>Only an in-application path is honoured. The value arrives in a query
 * string anyone can craft, so a link to the sign-in page must not be able to
 * bounce an operator to another site once they authenticate.
 */
export function safeRedirect(value: unknown): string | null {
  if (typeof value !== 'string') return null
  // A protocol-relative `//host` is an absolute URL wearing a relative path.
  if (!value.startsWith('/') || value.startsWith('//')) return null
  // Returning to the sign-in page after signing in would be a loop.
  return value === '/login' || value.startsWith('/login?') ? null : value
}
