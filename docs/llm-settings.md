# LLM provider settings

ArchMind exposes runtime chat-model configuration at `/#/settings`. The page is
capability-driven: the backend returns each provider's field descriptors and
the Vue client renders the corresponding controls. Provider names and
provider-specific fields do not leak into the generic chat, retrieval, or
storage model.

## Supported providers

| Settings option | Adapter | Default API root | Required provider values |
| --- | --- | --- | --- |
| Ollama | Native Ollama chat | `http://localhost:11434` | base URL, installed model |
| OpenAI | OpenAI-compatible chat completions | `https://api.openai.com/v1` | API key, model, data-sharing acknowledgement; organization/project are optional |
| Anthropic | Native Messages API | `https://api.anthropic.com` | API key, model, API version, data-sharing acknowledgement |
| DeepSeek | OpenAI-compatible | `https://api.deepseek.com` | API key, model, acknowledgement; thinking mode selects the `thinking` request member |
| Kimi / Moonshot | OpenAI-compatible | `https://api.moonshot.ai/v1` | API key, model, acknowledgement |
| Google Gemini | OpenAI-compatible | `https://generativelanguage.googleapis.com/v1beta/openai` | API key, model, acknowledgement |
| Mistral AI | OpenAI-compatible | `https://api.mistral.ai/v1` | API key, model, acknowledgement |
| Groq | OpenAI-compatible | `https://api.groq.com/openai/v1` | API key, model, acknowledgement |
| xAI | OpenAI-compatible | `https://api.x.ai/v1` | API key, model, acknowledgement |
| OpenRouter | OpenAI-compatible | `https://openrouter.ai/api/v1` | API key, model, acknowledgement; site URL/application name are optional |
| Together AI | OpenAI-compatible | `https://api.together.ai/v1` | API key, model, acknowledgement |
| Fireworks AI | OpenAI-compatible | `https://api.fireworks.ai/inference/v1` | API key, model, acknowledgement |
| Perplexity | OpenAI-compatible | `https://api.perplexity.ai` | API key, model, acknowledgement |
| Azure OpenAI | Azure deployment chat completions | resource endpoint | API key, deployment, API version, acknowledgement |
| LM Studio | OpenAI-compatible | `http://localhost:1234/v1` | base URL, model; API key optional |
| vLLM | OpenAI-compatible | `http://localhost:8000/v1` | base URL, model; API key optional |
| Custom OpenAI-compatible | OpenAI-compatible | operator supplied | allowed base URL, model, acknowledgement; API key optional |

The presets are based on the providers' official API documentation:
[OpenAI chat and models](https://developers.openai.com/api/reference/resources/chat),
[OpenAI structured outputs](https://developers.openai.com/api/docs/guides/structured-outputs),
[Anthropic Messages](https://platform.claude.com/docs/en/api/messages),
[Ollama chat](https://docs.ollama.com/api/chat),
[Ollama model discovery](https://docs.ollama.com/api/tags),
[DeepSeek JSON mode](https://api-docs.deepseek.com/guides/json_mode),
[DeepSeek thinking mode](https://api-docs.deepseek.com/guides/thinking_mode),
[Kimi API](https://platform.kimi.ai/docs/api/overview),
[Gemini OpenAI compatibility](https://ai.google.dev/gemini-api/docs/openai),
[Mistral API](https://docs.mistral.ai/api),
[Groq API](https://console.groq.com/docs/api-reference),
[xAI structured outputs](https://docs.x.ai/developers/model-capabilities/text/structured-outputs),
[OpenRouter structured outputs](https://openrouter.ai/docs/guides/features/structured-outputs),
[Together OpenAI compatibility](https://docs.together.ai/docs/inference/openai-compatibility),
and [Fireworks chat completions](https://docs.fireworks.ai/api-reference/post-chatcompletions).

Native AWS Bedrock IAM, Google Vertex service-account authentication, Azure
Entra ID, and provider-specific streaming/tool APIs are intentionally not
presented as working options. They require dedicated authentication adapters;
they should not be simulated with long-lived credentials in generic fields.
An ordinary API-key-based OpenAI-compatible corporate gateway can use the
custom option.

## Workflow and validation

1. Choose a provider. The form replaces its fields from the selected
   capability descriptor.
2. Enter a model manually or load the provider's current model list.
3. Choose `JSON Schema`, `JSON object`, or `Prompt only`. Structured-output
   support can vary by model; use `Prompt only` when a model rejects
   `response_format`.
4. Set the bounded request timeout, total attempts, output-token limit, and
   token-limit parameter. For Ollama, also set a context window large enough
   for both the retrieved grounded prompt and the response. Current
   OpenAI/Azure reasoning deployments normally use `max_completion_tokens`;
   older compatible APIs may require `max_tokens` or no token-limit field.
   When a provider exposes a thinking control, hidden reasoning is charged and
   truncated against the same output-token limit as the answer. Keep thinking
   off for grounded answers unless the output-token limit is raised
   accordingly; otherwise the provider returns a truncated or empty completion.
5. For a cloud route, explicitly acknowledge transmission of retrieved
   repository excerpts.
6. Use **Test connection**. This performs a short non-streaming inference, not
   merely a `/models` check.
7. Save and enable the configuration. The next LLM-backed chat turn uses the
   saved revision without a restart.

API-key prefixes are not treated as a stable format contract. Validation rejects
blank required credentials, control characters, and excessive lengths, while
the connection test verifies the key/model against the actual provider.

A blank secret field means “keep the configured value.” Removing a credential
requires the explicit clear action. Secrets are never returned to the browser;
the read model exposes only the names of configured secret fields.

## Server security settings

| Environment variable | Purpose |
| --- | --- |
| `ARCHMIND_SETTINGS_ENCRYPTION_KEY` | Base64-encoded 32-byte AES key. Required before an API credential can be persisted. Keep it in the deployment secret store. |
| `ARCHMIND_SETTINGS_ADMIN_TOKEN` | Protects save/test/model-discovery requests through `X-ArchMind-Settings-Token`. When both this and the local-development flag are absent, Settings writes are disabled. |
| `ARCHMIND_SETTINGS_ALLOW_LOOPBACK_WRITES` | Defaults to `false`. Set to `true` only for a directly accessed local development process; requests with forwarding headers are still rejected. Never enable it behind a reverse proxy. |
| `ARCHMIND_SETTINGS_ALLOWED_PROVIDER_ORIGINS` | Comma-separated exact origins for corporate/custom endpoints, for example `https://llm.example.net,http://ollama:11434`. |

Provider credentials are stored as one AES-256-GCM encrypted credential map with
a fresh random nonce. The master key is never stored in PostgreSQL. Losing the
master key makes stored credentials unreadable; back it up and rotate it through
a controlled migration. With an unavailable old key, the UI reports
`SECRET_UNAVAILABLE`; replacing every configured credential re-encrypts the new
values with the current key without first decrypting the obsolete blob.

The endpoint policy accepts exact built-in origins, literal loopback endpoints,
approved custom origins, and valid Azure resource hosts. It rejects credentials
inside URLs, query/fragment components on API roots, cloud metadata hosts,
unapproved origins, and redirects. HTTP is limited to literal loopback or an
explicitly approved Ollama, LM Studio, or vLLM origin; other provider routes
must use HTTPS so credentials and retrieved context are not sent in cleartext.

When ArchMind runs in Docker, `localhost` inside the application container is
the application container, not the Ollama container. Use
`http://ollama:11434` and allow the origin. Browser traffic to a container is
not necessarily seen as socket loopback, so set an administrator token:

```bash
export ARCHMIND_SETTINGS_ENCRYPTION_KEY="$(openssl rand -base64 32)"
export ARCHMIND_SETTINGS_ADMIN_TOKEN="replace-with-a-random-operator-token"
export ARCHMIND_SETTINGS_ALLOWED_PROVIDER_ORIGINS="http://ollama:11434"
docker compose up --build
```

The Compose bootstrap pulls the embedding model and
`${OLLAMA_CHAT_MODEL:-gemma3:4b}`. To use another chat model, pull it and select
its exact name in Settings:

```bash
docker compose exec ollama ollama pull <chat-model>
```

Use `http://ollama:11434` when ArchMind itself runs in the Compose network, and
`http://localhost:11434` when ArchMind runs directly from IntelliJ/the host.

## HTTP API

All paths are below the application context `/archmind`.

| Method and path | Purpose |
| --- | --- |
| `GET /api/settings/llm` | Read the redacted active settings plus all provider capability descriptors |
| `POST /api/settings/llm/models` | Discover model identifiers for the draft configuration |
| `POST /api/settings/llm/test` | Run a minimal inference with the draft configuration |
| `PUT /api/settings/llm` | Validate and atomically save/enable the draft |

Mutation requests carry an optimistic `version`. A stale update returns
`409 LLM_SETTINGS_CHANGED`; the UI must reload instead of overwriting another
operator's changes. Test/model/save failures return sanitized errors and never
include upstream response bodies, authorization headers, plaintext secrets, or
ciphertext.
