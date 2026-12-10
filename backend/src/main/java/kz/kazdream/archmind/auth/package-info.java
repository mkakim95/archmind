/**
 * Interactive authentication for the application's own operators.
 *
 * <p>The module knows nothing about indexed repositories. It answers one
 * question for every request that reaches a protected endpoint: does the caller
 * hold a live session? Credential checking, session lifetime, and the servlet
 * filter that enforces the answer all live behind this boundary, so no other
 * module carries authentication code.
 */
package kz.kazdream.archmind.auth;
