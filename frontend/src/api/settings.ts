import { requestJson } from './http'
import type {
  LlmModelsResponse,
  LlmSettingsView,
  TestLlmSettingsResponse,
  UpdateLlmSettingsRequest,
} from './types'

const LLM_SETTINGS_PATH = 'api/settings/llm'
const SETTINGS_TOKEN_HEADER = 'X-ArchMind-Settings-Token'

export function getLlmSettings(): Promise<LlmSettingsView> {
  return requestJson<LlmSettingsView>(LLM_SETTINGS_PATH)
}

export function updateLlmSettings(
  request: UpdateLlmSettingsRequest,
  adminToken: string,
): Promise<LlmSettingsView> {
  return requestJson<LlmSettingsView>(LLM_SETTINGS_PATH, {
    method: 'PUT',
    headers: settingsHeaders(adminToken),
    body: JSON.stringify(request),
  })
}

export function testLlmSettings(
  request: UpdateLlmSettingsRequest,
  adminToken: string,
): Promise<TestLlmSettingsResponse> {
  return requestJson<TestLlmSettingsResponse>(`${LLM_SETTINGS_PATH}/test`, {
    method: 'POST',
    headers: settingsHeaders(adminToken),
    body: JSON.stringify(request),
  })
}

export function listLlmModels(
  request: UpdateLlmSettingsRequest,
  adminToken: string,
): Promise<LlmModelsResponse> {
  return requestJson<LlmModelsResponse>(`${LLM_SETTINGS_PATH}/models`, {
    method: 'POST',
    headers: settingsHeaders(adminToken),
    body: JSON.stringify(request),
  })
}

function settingsHeaders(adminToken: string): HeadersInit | undefined {
  const token = adminToken.trim()
  return token ? { [SETTINGS_TOKEN_HEADER]: token } : undefined
}
