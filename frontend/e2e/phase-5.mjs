import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { mkdir, open, readFile, writeFile } from 'node:fs/promises'
import { createServer } from 'node:net'
import { delimiter, join } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'

const project = fileURLToPath(new URL('../../', import.meta.url))
const frontend = join(project, 'frontend')
const backend = join(project, 'backend')
const run = join(project, '.integration', 'phase-5-' + Date.now())
const evidence = []
const processes = new Set()
const suffix = randomUUID().slice(0, 8)
const password = 'Synthetic browser passphrase 26'
const basePath = '/api/v1'
await mkdir(run, { recursive: true })

async function freePort() {
  const server = createServer()
  await new Promise((resolve, reject) => server.once('error', reject).listen(0, '127.0.0.1', resolve))
  const { port } = server.address()
  await new Promise((resolve, reject) => server.close(error => error ? reject(error) : resolve()))
  return port
}

async function start(name, executable, args, cwd, env = process.env, controlled = false) {
  const log = await open(join(run, name + '.log'), 'w')
  try {
    const child = spawn(executable, args, { cwd, env, stdio: [controlled ? 'pipe' : 'ignore', log.fd, log.fd], windowsHide: true })
    processes.add(child)
    child.once('exit', () => processes.delete(child))
    child.once('error', error => console.error(name, error.message))
    return child
  } finally {
    await log.close()
  }
}

async function waitFor(description, read) {
  const end = Date.now() + 30_000
  while (Date.now() < end) {
    const result = await read().catch(() => null)
    if (result) return result
    await delay(125)
  }
  throw new Error('Timed out waiting for ' + description)
}

async function checkpoint(description, page, file) {
  evidence.push(description)
  console.log(description)
  if (page && file) await page.screenshot({ path: join(run, file), fullPage: true, animations: 'disabled' })
}

const webPort = await freePort()
const origin = 'http://127.0.0.1:' + webPort
const classpath = [join(backend, 'target', 'test-classes'), join(backend, 'target', 'classes'),
  (await readFile(join(backend, 'target', 'phase2-test-classpath.txt'), 'utf8')).trim()].join(delimiter)

async function api(context, method, path, data, status = 200, version) {
  const accepts = 'application/json, application/problem+json'
  const headers = { Accept: accepts }
  if (version) headers['If-Match'] = version
  if (method !== 'GET') {
    const token = await context.request.get(basePath + '/auth/csrf')
    assert.equal(token.status(), 200)
    Object.assign(headers, { Origin: origin, 'X-CSRF-TOKEN': (await token.json()).data.token,
      'Idempotency-Key': randomUUID() })
  }
  const response = await context.request.fetch(basePath + path, { method, data, headers })
  assert.equal(response.status(), status, method + ' ' + path + ' returned ' + response.status())
  return status === 204 ? null : (await response.json()).data
}

function account(label, displayName) {
  return { email: label + '-' + suffix + '@example.test', password, displayName }
}

async function register(context, user) {
  await api(context, 'POST', '/auth/register', user, 201)
}

async function loginBrowser(page, user) {
  await page.goto('/login')
  await page.getByLabel('邮箱', { exact: true }).fill(user.email)
  await page.getByLabel('密码', { exact: true }).fill(user.password)
  await page.getByRole('button', { name: '登录', exact: true }).click()
  await page.waitForURL(url => !['/login', '/register'].includes(url.pathname))
}

async function joinTenant(owner, member, user, tenant, role) {
  const invitation = await api(owner, 'POST', tenant + '/invitations', { email: user.email }, 201)
  const joined = await api(member, 'POST', '/invitations/accept', { inviteCode: invitation.inviteCode })
  if (role) await api(owner, 'PUT', tenant + '/members/' + joined.membership.id + '/roles',
    { roleCodes: [role], reason: '独立浏览器测试角色' })
}

async function chooseLabeledOption(page, label, option) {
  const input = page.getByLabel(label, { exact: true })
  if (await input.evaluate(node => node.tagName === 'SELECT')) {
    await input.selectOption({ label: option })
  } else {
    await input.click()
    await page.getByRole('option', { name: option, exact: true }).click()
  }
}

async function command(context, ticket, action, reason) {
  const current = await context.request.get(basePath + ticket)
  assert.equal(current.status(), 200)
  return api(context, 'POST', ticket + '/transitions', reason ? { action, reason } : { action }, 200, current.headers().etag)
}

const button = (context, name) => context.getByRole('button', { name, exact: true }).click()
const title = '合成实验室服务协作'
const content = Buffer.from('CaseCircuit 合成附件，仅用于隔离浏览器测试。\n', 'utf8')
const fileName = 'synthetic-lab.txt'
const backendEnv = Object.fromEntries(Object.entries(process.env).filter(([name]) =>
  !/^(SPRING_|CASECIRCUIT_|MYSQL_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$)/i.test(name)))
const externalOrigins = new Set()
let browser
let passed = false
try {
  const worker = await start('backend', process.env.CASECIRCUIT_JAVA || 'java',
    ['-cp', classpath, 'com.casecircuit.PhaseFiveBrowserApplication', origin], backend, backendEnv, true)
  const apiPort = await waitFor('isolated backend', async () =>
    /Tomcat started on port (\d+)/.exec(await readFile(join(run, 'backend.log'), 'utf8'))?.[1])
  let sequence = 0
  async function tick(seconds = 0) {
    const token = String(++sequence)
    await new Promise((resolve, reject) => worker.stdin.write(token + ' ' + seconds + '\n', error => error ? reject(error) : resolve()))
    await waitFor('worker receipt', async () => (await readFile(join(run, 'backend.log'), 'utf8')).includes('CASE_BROWSER_TIME ' + token + ' '))
  }
  await start('preview', process.execPath,
    ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', String(webPort), '--strictPort'],
    frontend, { ...process.env, CASECIRCUIT_API_PROXY: 'http://127.0.0.1:' + apiPort })
  await waitFor('same-origin API', async () =>
    (await fetch(origin + basePath + '/health', { signal: AbortSignal.timeout(1200) })).ok)

  browser = await chromium.launch({ channel: 'msedge', headless: true, downloadsPath: run,
    args: ['--disable-background-networking'] })
  console.log('Edge', browser.version())
  const desktop = { baseURL: origin, viewport: { width: 1440, height: 900 }, serviceWorkers: 'block' }
  const requesterContext = await browser.newContext({ ...desktop, viewport: { width: 390, height: 844 } })
  const ownerContext = await browser.newContext(desktop)
  const dispatcherContext = await browser.newContext(desktop)
  const agentContext = await browser.newContext(desktop)
  const people = [
    [ownerContext, account('owner', '合成所有者')],
    [requesterContext, account('requester', '合成请求者')],
    [dispatcherContext, account('dispatcher', '合成调度员')],
    [agentContext, account('agent', '合成处理人员')],
  ]
  const pages = []
  for (const [context, person] of people) {
    await context.route('**/*', route => {
      const url = new URL(route.request().url())
      if (!['http:', 'https:'].includes(url.protocol) || url.origin === origin) return route.continue()
      externalOrigins.add(url.origin)
      return route.abort('blockedbyclient')
    })
    await register(context, person)
    const page = await context.newPage()
    page.setDefaultTimeout(15_000)
    await loginBrowser(page, person)
    pages.push(page)
  }
  const [owner, requester, dispatcher, agent] = pages
  const a = await api(ownerContext, 'POST', '/tenants', { name: 'Northstar Lab', slug: 'north-' + suffix, reportZone: 'UTC' }, 201)
  const b = await api(ownerContext, 'POST', '/tenants', { name: 'Blue Harbor Studio', slug: 'blue-' + suffix, reportZone: 'UTC' }, 201)
  const aApi = '/tenants/' + a.id
  const bApi = '/tenants/' + b.id
  const aWeb = '/t/' + a.id
  const bWeb = '/t/' + b.id
  const category = await api(ownerContext, 'POST', aApi + '/categories', { code: 'LAB', name: '实验室服务' }, 201)
  await joinTenant(ownerContext, requesterContext, people[1][1], aApi)
  await joinTenant(ownerContext, requesterContext, people[1][1], bApi)
  await joinTenant(ownerContext, dispatcherContext, people[2][1], aApi, 'DISPATCHER')
  await joinTenant(ownerContext, agentContext, people[3][1], aApi, 'AGENT')

  const stream = agent.waitForResponse(response => response.url().endsWith(aApi + '/notifications/stream')
    && response.ok() && response.headers()['content-type'].includes('text/event-stream'))
  await agent.goto(aWeb + '/notifications')
  await stream
  await requester.goto(aWeb + '/tickets/new')
  await requester.getByLabel('标题', { exact: true }).fill(title)
  await requester.getByLabel('详细描述', { exact: true }).fill('仅用于阶段 5 合成验收的一条服务请求。')
  await chooseLabeledOption(requester, '分类', '实验室服务')
  await button(requester, '正式提交')
  await requester.waitForURL(new RegExp(aWeb + '/tickets/[0-9a-f-]{36}$'))
  const webDetail = new URL(requester.url()).pathname
  const ticket = webDetail.split('/').at(-1)
  const ticketApi = aApi + '/tickets/' + ticket
  await dispatcher.goto(webDetail)
  await button(dispatcher, '分派工单')
  await chooseLabeledOption(dispatcher, '处理人员', people[3][1].displayName)
  await button(dispatcher.getByRole('dialog'), '确认分派')
  await waitFor('committed assignment', async () => (await api(dispatcherContext, 'GET', ticketApi)).status === 'ASSIGNED')
  await tick()
  await agent.locator('.notification-count[aria-label="1 条未读通知"]').waitFor({ timeout: 12_000 })
  const firstNotice = (await api(agentContext, 'GET', aApi + '/notifications'))[0]
  assert.equal(firstNotice.ticketId, ticket)
  assert.equal(firstNotice.readAt, null)
  await checkpoint('处理人员的独立 Edge 会话通过 SSE 收到分派更新', agent, '01-notification-desktop-dark.png')
  await agent.getByRole('link', { name: '查看工单', exact: true }).click()
  await agent.waitForURL('**' + webDetail)
  await waitFor('persisted read status', async () =>
    (await api(agentContext, 'GET', aApi + '/notifications')).find(row => row.id === firstNotice.id)?.readAt)
  await agent.reload()
  await agent.getByRole('heading', { name: title, exact: true }).waitFor()
  await checkpoint('从通知跳转到授权工单，刷新后保留首次已读时间')

  const attachments = requester.getByRole('region', { name: '工单附件', exact: true })
  await requester.getByLabel('选择文件', { exact: true }).setInputFiles({ name: fileName, mimeType: 'text/plain', buffer: content })
  await button(requester, '上传附件')
  const findAttachment = async name => (await api(requesterContext, 'GET', ticketApi + '/attachments')).find(row => row.displayName === name)
  const pending = await waitFor('quarantined attachment', () => findAttachment(fileName))
  assert.notEqual(pending.status, 'AVAILABLE')
  const contentPath = basePath + ticketApi + '/attachments/' + pending.id + '/content'
  const refused = await requesterContext.request.get(contentPath)
  assert.ok(refused.status() >= 400)
  await tick()
  await waitFor('available attachment', async () => (await findAttachment(fileName))?.status === 'AVAILABLE')
  await agent.reload()
  const download = agent.waitForEvent('download')
  await button(agent, '下载 ' + fileName)
  assert.deepEqual(await readFile(await (await download).path()), content)
  const foreign = await requesterContext.request.get(basePath + bApi + '/tickets/' + ticket + '/attachments/' + pending.id + '/content')
  assert.equal(foreign.status(), 404)

  const rejectedName = 'synthetic-scan-refusal.txt'
  await requester.getByLabel('选择文件', { exact: true }).setInputFiles({ name: rejectedName, mimeType: 'text/plain',
    buffer: Buffer.from('[ATTACHMENT-TEST-REJECT] Synthetic marker only.', 'utf8') })
  await button(requester, '上传附件')
  const quarantined = await waitFor('test marker quarantined', () => findAttachment(rejectedName))
  await tick()
  await waitFor('test policy scanner rejected file', async () => (await findAttachment(rejectedName))?.status === 'REJECTED')
  const badDownload = await requesterContext.request.get(basePath + ticketApi + '/attachments/' + quarantined.id + '/content')
  assert.ok(badDownload.status() >= 400)
  await requester.reload()
  await attachments.getByText(fileName, { exact: true }).waitFor()
  assert.ok(await requester.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
  await checkpoint('隔离测试扫描驱动附件状态，授权下载逐字节一致，其他租户和拒绝文件无法下载',
    requester, '02-attachments-mobile-dark.png')

  await button(agent, '开始处理')
  await waitFor('in progress', async () => (await api(agentContext, 'GET', ticketApi)).status === 'IN_PROGRESS')
  await tick(120)
  await requesterContext.setOffline(true)
  await agent.getByLabel('回复内容', { exact: true }).fill('合成处理人员已完成初步检查。')
  const reply = agent.waitForResponse(response => response.url().endsWith(ticketApi + '/comments')
    && response.request().method() === 'POST' && response.status() === 201)
  await button(agent, '发布回复')
  await reply
  await tick()
  await requesterContext.setOffline(false)
  await requester.goto(aWeb + '/notifications')
  await requester.getByRole('heading', { name: '通知中心', exact: true }).waitFor()
  const recovered = await api(requesterContext, 'GET', aApi + '/notifications')
  assert.ok(recovered.some(row => row.ticketId === ticket && /COMMENT|REPLY/.test(row.type)))
  await requester.reload()
  await requester.getByRole('link', { name: '查看工单', exact: true }).first().waitFor()
  await checkpoint('请求者离线期间提交公开回复，恢复连接并刷新后从持久化通知补齐')

  await command(agentContext, ticketApi, 'RESOLVE', '合成问题已解决')
  await command(requesterContext, ticketApi, 'CLOSE')
  const reopened = await command(requesterContext, ticketApi, 'REOPEN', '合成故障再次出现')
  assert.equal(reopened.cycleNo, 2)
  const range = 'from=2026-12-02&to=2026-12-03&categoryId=' + category.id
  const summary = await api(ownerContext, 'GET', aApi + '/analytics/summary?' + range)
  assert.equal(summary.totalSubmitted, 1)
  assert.equal(summary.resolvedCycles, 1)
  assert.equal(summary.queued, 1)
  assert.equal(summary.responseSla.met, 1)
  assert.equal(summary.resolutionSla.met, 1)
  await owner.goto(aWeb + '/analytics')
  await owner.getByRole('heading', { name: '运营分析', exact: true }).waitFor()
  await owner.getByLabel('开始日期', { exact: true }).fill('2026-12-02')
  await owner.getByLabel('截止日期', { exact: true }).fill('2026-12-03')
  await chooseLabeledOption(owner, '工单分类', '实验室服务')
  await button(owner, '应用筛选')
  await owner.locator('.report-trend-chart svg').waitFor()
  await button(owner, '切换浅色主题')
  assert.equal(await owner.locator('html').getAttribute('data-theme'), 'light')
  await checkpoint('按日期和分类核对真实 KPI，响应与解决周期分开，运营图表切换浅色',
    owner, '03-analytics-desktop-light.png')

  await api(requesterContext, 'GET', aApi + '/analytics/summary?' + range, undefined, 403)
  await requester.getByLabel('切换组织').selectOption(b.id)
  await requester.waitForURL('**' + bWeb + '**')
  await api(requesterContext, 'GET', bApi + '/tickets/' + ticket, undefined, 404)
  assert.ok((await api(requesterContext, 'GET', bApi + '/notifications')).every(row => row.ticketId !== ticket))
  await button(requester, '退出登录')
  await button(requester.getByRole('dialog'), '退出登录')
  await requester.getByRole('heading', { name: '登录 CaseCircuit', exact: true }).waitFor()
  assert.equal(externalOrigins.size, 0, 'Unexpected browser application origin')
  await checkpoint('租户切换后通知和工单隔离，退出后返回登录，未观察到外部页面请求')
  passed = true
  console.log('Evidence directory:', run)
} catch (error) {
  for (const [index, context] of (browser?.contexts() ?? []).entries()) {
    const [page] = context.pages()
    if (page) await page.screenshot({ path: join(run, 'failure-' + index + '.png'), fullPage: true }).catch(() => {})
  }
  throw error
} finally {
  await browser?.close()
  for (const process of processes) if (process.pid && process.exitCode === null && process.signalCode === null) process.kill()
  await writeFile(join(run, 'checkpoints.json'), JSON.stringify({ edge: browser?.version(), database: 'isolated H2',
    scanning: 'synthetic test adapter only', externalRequestOrigins: externalOrigins.size, passed, evidence }, null, 2))
}
