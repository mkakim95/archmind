import type { ApiErrorResponse } from './types'
import {
  localizedApiMessage,
  localizedFieldErrors,
  locale,
  t,
} from '@/i18n'

const JSON_CONTENT_TYPE = 'application/json'

/**
 * Called whenever the backend refuses a request for want of a session. Any view
 * may be the one that discovers the session lapsed, so the reaction is
 * registered once by the session store rather than repeated at every call site.
 */
let unauthorizedHandler: (() => void) | null = null

export function onUnauthorized(handler: (() => void) | null): void {
  unauthorizedHandler = handler
}

export class ApiClientError extends Error {
  readonly status: number
  readonly code: string
  readonly fieldErrors: Record<string, string>
  readonly path: string | null

  constructor(
    status: number,
    code: string,
    message: string,
    fieldErrors: Record<string, string> = {},
    path: string | null = null,
    options?: ErrorOptions,
  ) {
    super(message, options)
    this.name = 'ApiClientError'
    this.status = status
    this.code = code
    this.fieldErrors = fieldErrors
    this.path = path
  }
}

export async function requestJson<T>(input: RequestInfo | URL, init: RequestInit = {}): Promise<T> {
  const headers = new Headers(init.headers)
  if (!headers.has('Accept')) headers.set('Accept', JSON_CONTENT_TYPE)
  if (!headers.has('Accept-Language')) headers.set('Accept-Language', locale.value)
  if (init.body !== undefined && init.body !== null && !headers.has('Content-Type')) {
    headers.set('Content-Type', JSON_CONTENT_TYPE)
  }

  let response: Response
  try {
    response = await fetch(input, { credentials: 'same-origin', ...init, headers })
  } catch (cause) {
    throw new ApiClientError(
      0,
      'NETWORK_ERROR',
      t('http.networkError'),
      {},
      null,
      { cause },
    )
  }

  if (response.status === 204 || response.status === 205) return null as T

  const body = await readBody(response)
  if (!response.ok) {
    const error = errorFromResponse(response, body)
    // The signal is the status, not the code: a 401 from anywhere means this
    // browser no longer holds a session, whatever the endpoint called it.
    if (error.status === 401) unauthorizedHandler?.()
    throw error
  }

  if (body === null) {
    throw new ApiClientError(
      response.status,
      'INVALID_RESPONSE',
      t('http.emptyResponse'),
    )
  }
  if (typeof body === 'string') {
    throw new ApiClientError(
      response.status,
      'INVALID_RESPONSE',
      t('http.invalidJson'),
    )
  }

  return body as T
}

async function readBody(response: Response): Promise<unknown> {
  let text: string
  try {
    text = await response.text()
  } catch (cause) {
    throw new ApiClientError(
      response.status,
      'INVALID_RESPONSE',
      t('http.unreadableResponse'),
      {},
      null,
      { cause },
    )
  }

  if (!text.trim()) return null

  try {
    return JSON.parse(text) as unknown
  } catch {
    return text.trim()
  }
}

function errorFromResponse(response: Response, body: unknown): ApiClientError {
  const payload = isRecord(body) ? toApiErrorResponse(body) : null
  const serverMessage =
    stringValue(payload?.message) ??
    stringValue(payload?.detail) ??
    (typeof body === 'string' && body ? body : null) ??
    stringValue(response.statusText)
  const code = stringValue(payload?.code) ?? `HTTP_${response.status}`
  const path = stringValue(payload?.path) ?? stringValue(payload?.instance)
  const message = localizedApiMessage(code, response.status, serverMessage)

  return new ApiClientError(
    response.status,
    code,
    message,
    localizedFieldErrors(fieldErrors(payload?.fieldErrors)),
    path,
  )
}

function toApiErrorResponse(value: Record<string, unknown>): ApiErrorResponse {
  return value as ApiErrorResponse
}

function fieldErrors(value: unknown): Record<string, string> {
  if (!isRecord(value)) return {}

  return Object.fromEntries(
    Object.entries(value).filter((entry): entry is [string, string] => typeof entry[1] === 'string'),
  )
}

function stringValue(value: unknown): string | null {
  return typeof value === 'string' && value.trim() ? value : null
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}
