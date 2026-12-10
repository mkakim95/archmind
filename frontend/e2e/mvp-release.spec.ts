import { expect, test, type Page, type Route } from '@playwright/test'

const ORDERS_ID = '10000000-0000-0000-0000-000000000001'
const BILLING_ID = '10000000-0000-0000-0000-000000000002'
const JOB_ID = '20000000-0000-0000-0000-000000000001'
const COMMIT_SHA = 'abcdef0123456789abcdef0123456789abcdef01'
const INSUFFICIENT_DATA = 'Недостаточно данных для подтверждённого ответа.'
const CONTEXT_PATH = '/archmind'

const orders = catalogService({ id: ORDERS_ID, name: 'Orders', providerProjectId: 101 })

test('deployed candidate exposes the live services API', async ({ request }) => {
  const response = await request.get('api/services')

  expect(response.ok()).toBeTruthy()
  expect(response.headers()['content-type']).toContain('application/json')
  expect(await response.json()).toEqual(expect.any(Array))
})

test('packaged catalog route registers a service and exposes reindex status', async ({ page }) => {
  await startWithEnglishLocale(page)
  const pageErrors = capturePageErrors(page)
  const unexpectedRequests: string[] = []
  const services = [orders]
  let registeredDraft: Record<string, unknown> | null = null

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const url = new URL(request.url())

    if (request.method() === 'GET' && url.pathname === `${CONTEXT_PATH}/api/services`) {
      return fulfillJson(route, services)
    }
    if (request.method() === 'POST' && url.pathname === `${CONTEXT_PATH}/api/services`) {
      registeredDraft = request.postDataJSON() as Record<string, unknown>
      const registered = catalogService({
        ...registeredDraft,
        id: BILLING_ID,
        automaticIndexingAvailable: true,
        language: null,
        framework: null,
        frameworkVersion: null,
        buildTool: null,
        lastIndexedCommit: null,
        lastIndexingStatus: 'NOT_INDEXED',
      })
      services.unshift(registered)
      return fulfillJson(route, registered, 201)
    }
    if (
      request.method() === 'POST' &&
      url.pathname === `${CONTEXT_PATH}/api/services/${BILLING_ID}/reindex`
    ) {
      const queued = services.find((service) => service.id === BILLING_ID)
      if (queued) queued.lastIndexingStatus = 'PENDING'
      return fulfillJson(route, { requestId: JOB_ID, accepted: true }, 202)
    }
    // The catalog watches every run through one endpoint, whatever the size of the catalog.
    if (request.method() === 'GET' && url.pathname === `${CONTEXT_PATH}/api/indexing-jobs/active`) {
      const queued = services.find((service) => service.id === BILLING_ID)
      return fulfillJson(
        route,
        queued?.lastIndexingStatus === 'PENDING'
          ? [
              indexingJob({
                id: JOB_ID,
                serviceId: BILLING_ID,
                status: 'ACCEPTED',
                totalFiles: 0,
                processedFiles: 0,
                skippedFiles: 0,
                startedAt: null,
                claimAt: null,
                heartbeatAt: null,
              }),
            ]
          : [],
      )
    }

    return rejectUnexpected(route, unexpectedRequests)
  })

  const response = await page.goto('./#/services')
  expect(response?.ok()).toBeTruthy()
  expect(response?.headers()['content-type']).toContain('text/html')
  await expect(page).toHaveURL(/#\/services$/)
  await expect(page.getByRole('heading', { level: 1, name: 'Services' })).toBeVisible()
  await expect(page.locator('article.service-card').filter({ hasText: 'Orders' })).toBeVisible()

  await page.getByRole('button', { name: 'Register service' }).click()
  const editor = page.getByRole('dialog', { name: 'Service editor' })
  await editor.locator('input[name="name"]').fill('Billing')
  await editor
    .locator('input[name="repositoryUrl"]')
    .fill('https://gitlab.example.com/platform/billing.git')
  await editor.locator('input[name="providerProjectId"]').fill('202')
  await editor.locator('input[name="indexedBranch"]').fill('release/1.0')
  await editor.getByRole('button', { name: 'Register service' }).click()

  await expect(page.getByRole('status')).toContainText('Billing was registered.')
  expect(registeredDraft).toEqual({
    name: 'Billing',
    provider: 'GITLAB',
    repositoryUrl: 'https://gitlab.example.com/platform/billing.git',
    providerProjectId: 202,
    indexedBranch: 'release/1.0',
    active: true,
  })

  const billingCard = page.locator('article.service-card').filter({ hasText: 'Billing' })
  await expect(billingCard).toContainText('Properties are not detected yet')
  await billingCard.getByRole('button', { name: 'Full reindex' }).click()
  await expect(page.getByRole('status')).toContainText('Full reindex requested for Billing.')
  await expect(billingCard).toContainText('Pending')

  expect(unexpectedRequests).toEqual([])
  expect(pageErrors).toEqual([])
})

test('packaged service-details route shows a running index and recent job', async ({ page }) => {
  await startWithEnglishLocale(page)
  const pageErrors = capturePageErrors(page)
  const unexpectedRequests: string[] = []
  const runningJob = indexingJob({ status: 'RUNNING' })

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const url = new URL(request.url())

    if (
      request.method() === 'GET' &&
      url.pathname === `${CONTEXT_PATH}/api/services/${ORDERS_ID}`
    ) {
      return fulfillJson(route, { ...orders, lastIndexingStatus: 'RUNNING' })
    }
    if (request.method() === 'GET' && url.pathname === `${CONTEXT_PATH}/api/services`) {
      return fulfillJson(route, [orders])
    }
    if (
      request.method() === 'GET' &&
      url.pathname === `${CONTEXT_PATH}/api/services/${ORDERS_ID}/indexing-jobs`
    ) {
      return fulfillJson(route, [runningJob])
    }
    if (
      request.method() === 'GET' &&
      url.pathname === `${CONTEXT_PATH}/api/services/${ORDERS_ID}/indexing-jobs/${JOB_ID}`
    ) {
      return fulfillJson(route, runningJob)
    }
    if (
      request.method() === 'GET' &&
      url.pathname === `${CONTEXT_PATH}/api/services/${ORDERS_ID}/status`
    ) {
      return fulfillJson(route, {
        serviceId: ORDERS_ID,
        active: true,
        automaticIndexingAvailable: true,
        language: 'Java',
        framework: 'Spring Boot',
        frameworkVersion: '3.5.4',
        buildTool: 'Maven',
        lastIndexedCommit: COMMIT_SHA,
        lastIndexingStatus: 'RUNNING',
        updatedAt: '2026-07-22T10:01:00Z',
      })
    }
    if (request.method() === 'POST' && url.pathname === `${CONTEXT_PATH}/api/diagrams`) {
      return fulfillJson(route, null)
    }

    return rejectUnexpected(route, unexpectedRequests)
  })

  const response = await page.goto(`./#/services/${ORDERS_ID}`)
  expect(response?.ok()).toBeTruthy()
  await expect(page).toHaveURL(new RegExp(`#\/services\/${ORDERS_ID}$`))
  await expect(page.getByRole('heading', { level: 1, name: 'Orders' })).toBeVisible()
  await expect(page.locator('.detected-properties')).toContainText('Spring Boot 3.5.4')
  await expect(page.locator('.detected-properties')).not.toContainText('Framework version')

  const statusMetric = page.locator('.detail-metrics article').filter({ hasText: 'Indexing status' })
  await expect(statusMetric).toContainText('Indexing')
  await expect(page.getByRole('heading', { name: 'Full repository index' })).toBeVisible()
  await expect(page.locator('.current-job')).toContainText(
    '50% · 5 processed · 1 skipped · 0 deleted',
  )
  await expect(page.getByRole('button', { name: 'Indexing in progress' })).toBeDisabled()
  await expect(page.getByRole('heading', { name: 'Recent indexing jobs' })).toBeVisible()
  await expect(page.locator('.job-list')).toContainText('5/12 files')
  await expect(page.locator('.job-list')).toContainText('Indexing')

  expect(unexpectedRequests).toEqual([])
  expect(pageErrors).toEqual([])
})

test('packaged chat route renders evidence and Mermaid, then fails closed', async ({ page }) => {
  await startWithEnglishLocale(page)
  const pageErrors = capturePageErrors(page)
  const unexpectedRequests: string[] = []
  const chatRequests: Array<Record<string, unknown>> = []

  await page.route('**/api/**', async (route) => {
    const request = route.request()
    const url = new URL(request.url())

    if (request.method() === 'GET' && url.pathname === `${CONTEXT_PATH}/api/services`) {
      return fulfillJson(route, [orders])
    }
    if (request.method() === 'POST' && url.pathname === `${CONTEXT_PATH}/api/chat/messages`) {
      const body = request.postDataJSON() as Record<string, unknown>
      chatRequests.push(body)
      const question = String(body.question)
      return fulfillJson(
        route,
        question.includes('Redis') ? insufficientAnswer() : groundedAnswer(),
      )
    }

    return rejectUnexpected(route, unexpectedRequests)
  })

  const response = await page.goto('./#/chat')
  expect(response?.ok()).toBeTruthy()
  await expect(page).toHaveURL(/#\/chat$/)
  await expect(
    page.getByRole('heading', { level: 1, name: 'Ask about your architecture.' }),
  ).toBeVisible()

  await page.getByRole('checkbox', { name: /Orders/ }).check()
  await page.getByLabel('Your question').fill('How does Orders call Billing?')
  await page.getByRole('button', { name: 'Ask ArchMind' }).click()

  await expect(page.locator('.answer-text')).toHaveText(
    'The consumer calls the source service through the verified resource endpoint.',
  )
  await expect(page.getByRole('heading', { name: 'Source evidence' })).toBeVisible()
  await expect(page.locator('.evidence-path')).toHaveText(
    'src/main/java/com/acme/orders/BillingClient.java',
  )
  const sourceLink = page.getByRole('link', { name: /Open exact source/ })
  await expect(sourceLink).toHaveAttribute('href', new RegExp(`${COMMIT_SHA}.+#L31-36$`))
  await expect(sourceLink).toHaveAttribute('rel', 'noopener noreferrer')

  const diagram = page.locator('.mermaid-host svg[role="img"]')
  await expect(diagram).toBeVisible()
  await expect(diagram).toHaveAttribute('aria-label', 'combined architecture diagram')
  await expect(page.locator('.mermaid-host')).toContainText('Orders')
  await expect(page.locator('.mermaid-host')).toContainText('Billing')
  expect(
    await page.locator(
      '.mermaid-host script, .mermaid-host foreignObject, .mermaid-host iframe, .mermaid-host a',
    ).count(),
  ).toBe(0)

  await page.getByLabel('Your question').fill('Which Redis cache stores user sessions?')
  await page.getByRole('button', { name: 'Ask ArchMind' }).click()

  await expect(page.locator('.answer-text')).toHaveText(INSUFFICIENT_DATA)
  await expect(page.getByText('Insufficient data', { exact: true })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Source evidence' })).toHaveCount(0)
  await expect(page.getByRole('heading', { name: 'Architecture diagram' })).toHaveCount(0)
  expect(chatRequests).toHaveLength(2)
  expect(chatRequests[0]).toMatchObject({
    question: 'How does Orders call Billing?',
    serviceIds: [ORDERS_ID],
  })
  expect(chatRequests[1]).toMatchObject({
    sessionId: '30000000-0000-0000-0000-000000000001',
    question: 'Which Redis cache stores user sessions?',
    serviceIds: [ORDERS_ID],
  })
  expect(unexpectedRequests).toEqual([])
  expect(pageErrors).toEqual([])
})

function catalogService(overrides: Record<string, unknown> = {}) {
  return {
    id: ORDERS_ID,
    name: 'Orders',
    provider: 'GITLAB',
    repositoryUrl: 'https://gitlab.example.com/platform/orders.git',
    providerProjectId: 101,
    indexedBranch: 'main',
    language: 'Java',
    framework: 'Spring Boot',
    frameworkVersion: '3.5.4',
    buildTool: 'Maven',
    active: true,
    automaticIndexingAvailable: true,
    lastIndexedCommit: COMMIT_SHA,
    lastIndexingStatus: 'SUCCEEDED',
    createdAt: '2026-07-20T08:00:00Z',
    updatedAt: '2026-07-22T10:00:00Z',
    ...overrides,
  }
}

function indexingJob(overrides: Record<string, unknown> = {}) {
  return {
    id: JOB_ID,
    serviceId: ORDERS_ID,
    branch: 'main',
    targetCommit: COMMIT_SHA,
    type: 'FULL',
    trigger: 'MANUAL',
    status: 'COMPLETED',
    attemptCount: 1,
    totalFiles: 12,
    processedFiles: 5,
    skippedFiles: 1,
    deletedFiles: 0,
    failedFiles: 0,
    excludedFiles: 0,
    contextTotalFiles: 0,
    contextReadFiles: 0,
    acceptedAt: '2026-07-22T10:00:00Z',
    startedAt: '2026-07-22T10:00:01Z',
    finishedAt: null,
    claimAt: '2026-07-22T10:00:01Z',
    heartbeatAt: '2026-07-22T10:00:10Z',
    availableAt: '2026-07-22T10:00:00Z',
    cancellationRequested: false,
    failureSummary: null,
    ...overrides,
  }
}

function groundedAnswer() {
  const evidence = sourceEvidence()
  return {
    sessionId: '30000000-0000-0000-0000-000000000001',
    messageId: '40000000-0000-0000-0000-000000000001',
    mode: 'DIRECT',
    status: 'ANSWERED',
    answer: 'The consumer calls the source service through the verified resource endpoint.',
    evidence: [evidence],
    diagram: {
      type: 'COMBINED',
      mermaid: 'flowchart LR\n  orders["Orders"] -->|"CALLS HTTP"| billing["Billing"]',
      nodes: [
        { id: 'orders', serviceId: ORDERS_ID, type: 'SERVICE', label: 'Orders', evidenceIds: [] },
        {
          id: 'billing',
          serviceId: BILLING_ID,
          type: 'SERVICE',
          label: 'Billing',
          evidenceIds: [],
        },
      ],
      edges: [
        {
          id: 'relation-1',
          serviceId: ORDERS_ID,
          sourceNodeId: 'orders',
          targetNodeId: 'billing',
          type: 'CALLS_HTTP',
          evidenceIds: [evidence.id],
        },
      ],
      evidence: [evidence],
      truncated: false,
    },
  }
}

function insufficientAnswer() {
  return {
    sessionId: '30000000-0000-0000-0000-000000000001',
    messageId: '40000000-0000-0000-0000-000000000002',
    mode: 'DIRECT',
    status: 'INSUFFICIENT_DATA',
    answer: INSUFFICIENT_DATA,
    evidence: [],
    diagram: null,
  }
}

function sourceEvidence() {
  return {
    id: '50000000-0000-0000-0000-000000000001',
    repositoryId: '60000000-0000-0000-0000-000000000001',
    repository: 'platform/orders',
    filePath: 'src/main/java/com/acme/orders/BillingClient.java',
    startLine: 31,
    endLine: 36,
    commitSha: COMMIT_SHA,
    analyzer: 'spring-rest',
    confidence: 0.98,
    url: `https://gitlab.example.com/platform/orders/-/blob/${COMMIT_SHA}/src/main/java/com/acme/orders/BillingClient.java#L31-36`,
  }
}

function capturePageErrors(page: Page): string[] {
  const errors: string[] = []
  page.on('pageerror', (error) => errors.push(error.message))
  return errors
}

async function startWithEnglishLocale(page: Page) {
  await page.addInitScript(() => window.localStorage.setItem('archmind.locale', 'en'))
}

async function fulfillJson(route: Route, body: unknown, status = 200) {
  await route.fulfill({
    status,
    contentType: 'application/json',
    body: JSON.stringify(body),
  })
}

async function rejectUnexpected(route: Route, requests: string[]) {
  const request = route.request()
  requests.push(`${request.method()} ${new URL(request.url()).pathname}`)
  await fulfillJson(
    route,
    { code: 'UNEXPECTED_E2E_REQUEST', message: 'The browser test did not mock this API call.' },
    501,
  )
}
