import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { randomUUID } from 'node:crypto'
import { open, readFile, realpath, writeFile } from 'node:fs/promises'
import { readFileSync } from 'node:fs'
import { createServer } from 'node:net'
import { delimiter, join } from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { fileURLToPath } from 'node:url'
import { chromium } from 'playwright'

const project = fileURLToPath(new URL('../../', import.meta.url))
const frontend = join(project, 'frontend')
const backend = join(project, 'backend')
const run = await realpath(process.argv[2])
const phaseSeven = process.argv[3] === 'phase7'
const phase = phaseSeven ? 7 : 6
assert.equal(run.toLowerCase(), (await realpath(join(project, '.integration', 'phase-' + phase + '-mysql'))).toLowerCase())
const evidence = []
const processes = new Set()
const suffix = randomUUID().slice(0, 8)
const password = 'CaseCircuit synthetic ' + randomUUID()
const metrics = []
const basePath = '/api/v1'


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

async function api(context, method, path, data, status = 200, version, key = randomUUID()) {
  const accepts = 'application/json, application/problem+json'
  const headers = { Accept: accepts }
  if (version) headers['If-Match'] = version
  if (method !== 'GET') {
    const token = await context.request.get(basePath + '/auth/csrf')
    assert.equal(token.status(), 200)
    Object.assign(headers, { Origin: origin, 'X-CSRF-TOKEN': (await token.json()).data.token,
      'Idempotency-Key': key })
  }
  const response = await context.request.fetch(basePath + path, { method, data, headers })
  const valid = Array.isArray(status) ? status.includes(response.status()) : status === response.status()
  assert.ok(valid, method + ' ' + path + ' returned ' + response.status())
  return Array.isArray(status) ? response.status() : status === 204 ? null : (await response.json()).data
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
  return joined.membership.id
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

async function command(context, ticket, action, reason, waitingReason) {
  const current = await context.request.get(basePath + ticket)
  assert.equal(current.status(), 200)
  return api(context, 'POST', ticket + '/transitions', { action, reason, waitingReason }, 200, current.headers().etag)
}

const button = (context, name) => context.getByRole('button', { name, exact: true }).click()
const title = '合成实验室服务协作'
const content = Buffer.from('CaseCircuit 合成附件，仅用于隔离浏览器测试。\n', 'utf8')
const fileName = 'synthetic-lab.txt'
const backendEnv = Object.fromEntries(Object.entries(process.env).filter(([name]) =>
  !/^(SPRING_|CASECIRCUIT_|MYSQL_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$)/i.test(name)))
const externalOrigins = new Set()
async function verifyReliability({
  primary, aApi, aWeb, ownerContext, requesterContext, agentContext, dispatcherContext, category,
  agentMember, dispatcherMember, requester, dispatcher,
}) {
  const { control } = primary
  const peer = await backendWorker('peer-before-restart')
  let elapsed = 180
  const detail = draft => aApi + '/tickets/' + draft.id
  async function advance(secondWorker, seconds) {
    elapsed += seconds
    await Promise.all([control('advance ' + seconds), secondWorker.control('advance ' + seconds)])
  }
  async function fixture(label, assign = true) {
    const draft = await api(requesterContext, 'POST', aApi + '/tickets', {
      title: 'Synthetic Phase 7 ' + label, description: 'Isolated reliability evidence only.', categoryId: category.id,
    }, 201)
    const path = detail(draft)
    await command(requesterContext, path, 'SUBMIT')
    if (assign) {
      const etag = (await dispatcherContext.request.get(basePath + path)).headers().etag
      await api(dispatcherContext, 'POST', path + '/assignments',
        { assigneeMembershipId: agentMember, reason: 'Synthetic reliability assignment' }, 200, etag)
    }
    return draft
  }

  await peer.control('advance ' + elapsed)
  const raceEvidence = []
  for (const [action, target, waitingReason] of [['WAIT', 'PENDING', 'WAITING_REQUESTER'], ['RESOLVE', 'RESOLVED']]) {
    const subject = await fixture(action.toLowerCase())
    const path = detail(subject)
    await command(agentContext, path, 'START')
    const before = await control('counts ' + subject.id)
    await advance(peer, 1801)
    await peer.control('scan-hold')
    const updated = await command(agentContext, path, action, 'Synthetic concurrent ' + action, waitingReason)
    assert.equal(updated.status, target)
    const candidateCount = await peer.control('release')
    assert.ok(candidateCount >= 1)
    const cycle = (await api(ownerContext, 'GET', path + '/sla'))[0]
    assert.equal(cycle.response.result, 'BREACHED')
    assert.equal(cycle.resolution.result, 'BREACHED')
    if (action === 'WAIT') assert.ok(cycle.resolution.pausedAt)
    else assert.equal(cycle.endKind, 'RESOLVED')
    const after = await control('counts ' + subject.id)
    assert.equal(after.history, before.history + 1)
    assert.ok(after.audit > before.audit)
    assert.deepEqual([after.responseBreaches, after.resolutionBreaches, after.slaEvents], [1, 1, 2])
    raceEvidence.push({ action, state: updated.status, candidateCount, before, after })
  }
  await checkpoint('双 JVM 实际扫描已读取到期候选后，与人工暂停及解决交错，无重复里程碑、Outbox 或历史写入')

  await control('outbox')
  const forRevocation = await fixture('permission revocation', false)
  const restart = await fixture('recovery')
  const stream = dispatcher.waitForResponse(response => response.url().endsWith(aApi + '/notifications/stream')
    && response.ok() && response.headers()['content-type'].includes('text/event-stream'))
  await dispatcher.goto(aWeb + '/notifications')
  await stream
  await peer.control('outbox-hold')
  await api(ownerContext, 'PUT', aApi + '/members/' + dispatcherMember + '/roles',
    { roleCodes: ['REQUESTER'], reason: 'Phase 7 synthetic role revocation' })
  const afterRevocation = await peer.control('release')
  assert.ok(afterRevocation >= 1)
  const inbox = await api(dispatcherContext, 'GET', aApi + '/notifications')
  assert.ok(inbox.every(row => row.ticketId !== forRevocation.id))
  await api(dispatcherContext, 'GET', detail(forRevocation), undefined, 404)
  await checkpoint('SSE 订阅已建立时撤回调度权限，后台候选重新鉴权，原会话无法读取工单或补领通知')

  // A separate fresh assignment is required because the permission-race worker drained existing outbox rows.
  await api(ownerContext, 'PUT', aApi + '/members/' + dispatcherMember + '/roles',
    { roleCodes: ['DISPATCHER'], reason: 'Prepare synthetic restart fixture' })
  const crash = await fixture('transaction interrupted')
  const beforeCrash = await control('counts ' + crash.id)
  assert.deepEqual([beforeCrash.pendingAssignments, beforeCrash.assignmentNotices], [1, 0])
  await requester.route('**/api/v1/health*', route => route.abort('failed'))
  await requester.goto('/health')
  await requester.getByText('无法连接 API', { exact: true }).waitFor()
  await requester.unroute('**/api/v1/health*')
  await requester.goto(aWeb + '/notifications')
  await button(requester, '退出登录')
  await button(requester.getByRole('dialog'), '退出登录')
  await requester.getByRole('heading', { name: '登录 CaseCircuit', exact: true }).waitFor()
  await api(requesterContext, 'GET', '/users/me', undefined, [401])
  await checkpoint('移动端验证网络错误反馈和退出后的会话失效')

  await closeWorker(peer)
  await control('crash-delivery ' + crash.id)
  await closeWorker(primary, true)
  const resumed = await backendWorker('restarted')
  const second = await backendWorker('restarted-peer')
  elapsed += 1801
  await Promise.all([resumed.control('advance ' + elapsed), second.control('advance ' + elapsed)])
  const afterCrash = await resumed.control('counts ' + crash.id)
  assert.deepEqual(afterCrash, beforeCrash)
  const beforeCatchup = await resumed.control('counts ' + restart.id)
  assert.equal(beforeCatchup.resolutionBreaches, 0)
  await Promise.all([resumed.control('scan-hold'), second.control('scan-hold')])
  const duplicateScans = await Promise.all([resumed.control('release'), second.control('release')])
  assert.ok(duplicateScans.every(count => count >= 1))
  await Promise.all([resumed.control('outbox-hold'), second.control('outbox-hold')])
  const duplicateClaims = await Promise.all([resumed.control('release'), second.control('release')])
  assert.ok(duplicateClaims.every(count => count >= 1))
  const afterRecovery = await resumed.control('counts ' + crash.id)
  assert.deepEqual([afterRecovery.pendingAssignments, afterRecovery.processedAssignments, afterRecovery.assignmentNotices],
    [0, 1, 2])
  const afterCatchup = await resumed.control('counts ' + restart.id)
  assert.deepEqual([afterCatchup.responseBreaches, afterCatchup.resolutionBreaches, afterCatchup.slaEvents], [1, 1, 2])
  assert.equal(await second.control('outbox'), 0)
  assert.deepEqual(await second.control('counts ' + crash.id), afterRecovery)
  await Promise.all([closeWorker(resumed), closeWorker(second)])
  await writeFile(join(run, 'reliability.json'), JSON.stringify({
    races: raceEvidence, afterRevocation, beforeCrash, afterCrash, afterRecovery, beforeCatchup, afterCatchup,
    duplicateScans, duplicateClaims, logicalDowntimeSeconds: 1801, localProcessesExited: true,
  }, null, 2))
  await checkpoint('结束应用进程时未提交通知回滚，重启双实例补偿到期 SLA 和待投递事件，每位接收者仅一条通知')
}

let browser
let passed = false
let stage = 'backend startup'
let secret

async function backendWorker(name) {
  const child = await start(name, process.env.CASECIRCUIT_JAVA || 'java', [
    '-cp', classpath, 'com.casecircuit.PhaseSixBrowserApplication', origin, run, suffix,
    ...(phaseSeven ? ['phase7'] : []),
  ], backend, backendEnv, true)
  const log = () => readFile(join(run, name + '.log'), 'utf8')
  let length = secret.length
  while (length && (secret[length - 1] === 10 || secret[length - 1] === 13)) length--
  await new Promise((resolve, reject) => child.stdin.write(secret.subarray(0, length),
    error => error ? reject(error) : resolve()))
  child.stdin.write('\n')
  const apiPort = await waitFor('runtime MySQL TLS proof and local backend', async () =>
    /CASE_BROWSER_PORT (\d+)/.exec(await log())?.[1])
  let sequence = 0
  return {
    child, apiPort,
    async control(instruction) {
      const token = String(++sequence)
      await new Promise((resolve, reject) => child.stdin.write(token + ' ' + instruction + '\n',
        error => error ? reject(error) : resolve()))
      const output = await waitFor('worker receipt: ' + instruction.split(' ')[0], async () => {
        const current = await log()
        return current.includes('CASE_BROWSER_TIME ' + token + ' ') ? current : null
      })
      const result = output.split(/\r?\n/).find(line => line.startsWith('CASE_RESULT ' + token + ' '))
      return result ? JSON.parse(result.slice(13 + token.length)) : undefined
    },
  }
}

async function closeWorker({ child }, abrupt = false) {
  if (child.exitCode !== null || child.signalCode !== null) return
  const exit = new Promise(resolve => child.once('exit', resolve))
  if (abrupt) child.kill('SIGKILL')
  else child.stdin.end()
  assert.ok(await Promise.race([exit.then(() => true), delay(12_000, false, { ref: false })]), 'Worker did not exit')
}

try {
  secret = readFileSync(0)
  const primary = await backendWorker('backend')
  const { apiPort, control } = primary
  if (!phaseSeven) secret.fill(0)
  await checkpoint('Spring Boot 运行账号以 TLS 连接 MySQL 9.7.2，READ COMMITTED 和 UTC 会话校验通过')
  const tick = (seconds = 0) => control('tick ' + seconds)
  stage = 'preview and Edge login'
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
  stage = 'synthetic tenants, roles and SLA configuration'
  const a = await api(ownerContext, 'POST', '/tenants', { name: 'Northstar Lab', slug: 'p' + phase + '-north-' + suffix, reportZone: 'UTC' }, 201)
  const b = await api(ownerContext, 'POST', '/tenants', { name: 'Blue Harbor Studio', slug: 'p' + phase + '-blue-' + suffix, reportZone: 'UTC' }, 201)
  const aApi = '/tenants/' + a.id
  const bApi = '/tenants/' + b.id
  const aWeb = '/t/' + a.id
  const bWeb = '/t/' + b.id
  const category = await api(ownerContext, 'POST', aApi + '/categories', { code: 'LAB', name: '实验室服务' }, 201)
  await joinTenant(ownerContext, requesterContext, people[1][1], aApi)
  const blueMember = await joinTenant(ownerContext, requesterContext, people[1][1], bApi)
  const dispatcherMember = await joinTenant(ownerContext, dispatcherContext, people[2][1], aApi, 'DISPATCHER')
  const agentMember = await joinTenant(ownerContext, agentContext, people[3][1], aApi, 'AGENT')
  const calendar = await api(ownerContext, 'POST', aApi + '/business-calendars', {
    key: 'p6-lab', baseRevision: 0, zoneId: 'UTC', exceptions: [],
    weeklyIntervals: { [phaseSeven ? 2 : 3]: [{ start: '08:00', end: '17:00' }] },
  }, 201)
  await api(ownerContext, 'POST', aApi + '/sla-policies', {
    priority: 'P3', baseRevision: 1, name: 'Phase 6 synthetic SLA', calendarId: calendar.id,
    responseMinutes: 10, resolutionMinutes: 30, warningPct: 80, active: true,
  }, 201)
  await checkpoint('两个合成组织、四种独立会话角色及自定义 SLA 日历与策略持久化')
  stage = 'ticket creation, assignment and SSE'

  const stream = agent.waitForResponse(response => response.url().endsWith(aApi + '/notifications/stream')
    && response.ok() && response.headers()['content-type'].includes('text/event-stream'))
  await agent.goto(aWeb + '/notifications')
  await stream
  await requester.goto(aWeb + '/tickets/new')
  await requester.getByLabel('标题', { exact: true }).fill(title)
  await requester.getByLabel('详细描述', { exact: true }).fill('仅用于阶段 ' + phase + ' 合成验收的一条服务请求。')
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
  await control('parallel-delivery 0')
  await control('parallel-delivery 0')
  await agent.locator('.notification-count[aria-label="1 条未读通知"]').waitFor({ timeout: 12_000 })
  const firstNotice = (await api(agentContext, 'GET', aApi + '/notifications'))[0]
  assert.equal(firstNotice.ticketId, ticket)
  assert.equal(firstNotice.readAt, null)
  assert.equal((await api(agentContext, 'GET', aApi + '/notifications'))
    .filter(row => row.ticketId === ticket && row.type === firstNotice.type).length, 1)
  await checkpoint('处理人员的独立 Edge 会话通过 SSE 收到分派更新', agent, '01-notification-desktop-dark.png')
  await agent.getByRole('link', { name: '查看工单', exact: true }).click()
  await agent.waitForURL('**' + webDetail)
  await waitFor('persisted read status', async () =>
    (await api(agentContext, 'GET', aApi + '/notifications')).find(row => row.id === firstNotice.id)?.readAt)
  await agent.reload()
  await agent.getByRole('heading', { name: title, exact: true }).waitFor()
  await checkpoint('从通知跳转到授权工单，刷新后保留首次已读时间')

  stage = 'private upload and fail-closed download'
  const attachments = requester.getByRole('region', { name: '工单附件', exact: true })
  if (phaseSeven) {
    const listPath = basePath + ticketApi + '/attachments'
    const disabled = await requesterContext.request.get(listPath)
    assert.equal(disabled.status(), 503)
    assert.equal((await disabled.json()).code, 'ATTACHMENTS_DISABLED')
    const token = await requesterContext.request.get(basePath + '/auth/csrf')
    const upload = await requesterContext.request.post(listPath, {
      headers: { Origin: origin, 'X-CSRF-TOKEN': (await token.json()).data.token },
      multipart: { file: { name: fileName, mimeType: 'text/plain', buffer: content }, visibility: 'PUBLIC' },
    })
    assert.equal(upload.status(), 503)
    const download = await requesterContext.request.get(listPath + '/' + randomUUID() + '/content')
    assert.equal(download.status(), 503)
    await attachments.getByText('附件功能暂不可用', { exact: true }).waitFor()
    assert.equal(await requester.getByRole('button', { name: '上传附件', exact: true }).count(), 0)
    assert.ok(await requester.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
    await checkpoint('附件功能默认关闭，授权用户的列表、上传、下载均被拒绝，390 px 页面显示安全状态',
      requester, '02-attachments-mobile-dark.png')
  } else {
  await requester.getByLabel('选择文件', { exact: true }).setInputFiles({ name: fileName, mimeType: 'text/plain', buffer: content })
  await button(requester, '上传附件')
  const findAttachment = async name => (await api(requesterContext, 'GET', ticketApi + '/attachments')).find(row => row.displayName === name)
  const pending = await waitFor('quarantined attachment', () => findAttachment(fileName))
  assert.notEqual(pending.status, 'AVAILABLE')
  const contentPath = basePath + ticketApi + '/attachments/' + pending.id + '/content'
  const refused = await requesterContext.request.get(contentPath)
  assert.ok(refused.status() >= 400)
  await tick()
  const checked = await findAttachment(fileName)
  assert.ok(['QUARANTINED', 'SCAN_UNAVAILABLE'].includes(checked.status), 'Unexpected post-scan state: ' + checked.status)
  assert.ok((await requesterContext.request.get(contentPath)).status() >= 400)
  const foreign = await requesterContext.request.get(basePath + bApi + '/tickets/' + ticket + '/attachments/' + pending.id + '/content')
  assert.equal(foreign.status(), 404)
  await requester.reload()
  await attachments.getByText(fileName, { exact: true }).waitFor()
  assert.ok(await requester.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
  await checkpoint('实际应用扫描失败关闭（' + checked.status + '），本租户未扫描下载受限，跨租户返回 404',
    requester, '02-attachments-mobile-dark.png')
  }

  stage = 'work, replies and durable catch-up'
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

  const slaPath = ticketApi + '/sla'
  const activeCycle = (await api(agentContext, 'GET', slaPath))[0]
  assert.ok(activeCycle.response.completedAt)
  assert.equal(activeCycle.response.state, 'COMPLETED')
  const paused = await command(agentContext, ticketApi, 'WAIT', '等待合成信息', 'WAITING_REQUESTER')
  assert.equal(paused.status, 'PENDING')
  const pausedCycle = (await api(agentContext, 'GET', slaPath))[0]
  assert.equal(pausedCycle.resolution.state, 'PAUSED')
  await tick(60)
  assert.equal((await command(agentContext, ticketApi, 'RESUME', '合成信息已确认')).status, 'IN_PROGRESS')
  assert.notEqual((await api(agentContext, 'GET', slaPath))[0].resolution.state, 'PAUSED')
  await command(agentContext, ticketApi, 'RESOLVE', '合成问题已解决')
  await command(requesterContext, ticketApi, 'CLOSE')
  const reopened = await command(requesterContext, ticketApi, 'REOPEN', '合成故障再次出现')
  assert.equal(reopened.cycleNo, 2)
  const cycles = await api(ownerContext, 'GET', slaPath)
  assert.deepEqual(cycles.map(row => row.cycleNo), [2, 1])
  assert.ok((await api(ownerContext, 'GET', aApi + '/audit-logs')).length)
  await checkpoint('首次响应、等待请求者暂停、恢复、解决、结案、重开和两个 SLA 周期')
  stage = 'analytics, RBAC and cross-tenant scope'
  const fromDate = phaseSeven ? '2026-12-01' : '2026-12-02'
  const toDate = phaseSeven ? '2026-12-02' : '2026-12-03'
  const range = 'from=' + fromDate + '&to=' + toDate + '&categoryId=' + category.id
  const summary = await api(ownerContext, 'GET', aApi + '/analytics/summary?' + range)
  assert.equal(summary.totalSubmitted, 1)
  assert.equal(summary.resolvedCycles, 1)
  assert.equal(summary.queued, 1)
  assert.equal(summary.responseSla.met, 1)
  assert.equal(summary.resolutionSla.met, 1)
  await owner.goto(aWeb + '/analytics')
  await owner.getByRole('heading', { name: '运营分析', exact: true }).waitFor()
  await owner.getByLabel('开始日期', { exact: true }).fill(fromDate)
  await owner.getByLabel('截止日期', { exact: true }).fill(toDate)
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
  if (phaseSeven) {
    stage = 'worker races and restart'
    await verifyReliability({ primary, aApi, aWeb, ownerContext, requesterContext, agentContext, dispatcherContext,
      category, agentMember, dispatcherMember, requester, dispatcher })
  } else {
  stage = 'bounded concurrency and query plans'
  const payload = index => ({
    title: 'Phase 6 synthetic parallel ' + index, description: 'Synthetic acceptance only.', categoryId: category.id,
  })
  const createKey = randomUUID()
  const repeated = await api(requesterContext, 'POST', aApi + '/tickets', payload(1), 201, undefined, createKey)
  const replayed = await api(requesterContext, 'POST', aApi + '/tickets', payload(1), 201, undefined, createKey)
  assert.equal(repeated.id, replayed.id)
  await api(requesterContext, 'POST', aApi + '/tickets', payload(2), [409], undefined, createKey)
  const second = await api(requesterContext, 'POST', aApi + '/tickets', payload(2), 201)
  const parallel = await Promise.all([repeated, second].map(draft =>
    command(requesterContext, aApi + '/tickets/' + draft.id, 'SUBMIT')))
  assert.ok(parallel.every(draft => draft.number) && new Set(parallel.map(draft => draft.number)).size === 2)
  const parallelTicket = aApi + '/tickets/' + parallel[0].id
  const validator = (await dispatcherContext.request.get(basePath + parallelTicket)).headers().etag
  const assignmentStatuses = await Promise.all([1, 2].map(index =>
    api(dispatcherContext, 'POST', parallelTicket + '/assignments', {
      assigneeMembershipId: agentMember, reason: 'Synthetic concurrent assignment ' + index,
    }, [200, 412], validator)))
  assert.deepEqual(assignmentStatuses.sort(), [200, 412])
  assert.equal((await api(dispatcherContext, 'GET', parallelTicket + '/assignments')).length, 1)
  assert.equal((await api(dispatcherContext, 'GET', parallelTicket + '/history')).filter(row => row.action === 'ASSIGN').length, 1)
  await checkpoint('重复幂等键保持原工单；两路提交编号不同；并发分派只有一次成功，过期 ETag 返回 412')

  const rollbackDraft = await api(requesterContext, 'POST', aApi + '/tickets', payload('rollback'), 201)
  const rollbackPath = aApi + '/tickets/' + rollbackDraft.id
  const rollbackVersion = (await requesterContext.request.get(basePath + rollbackPath)).headers().etag
  const historyBefore = await api(requesterContext, 'GET', rollbackPath + '/history')
  await control('outbox-failure ' + rollbackDraft.id)
  await api(requesterContext, 'POST', rollbackPath + '/transitions', { action: 'SUBMIT' }, [500], rollbackVersion)
  const rolledBack = await api(requesterContext, 'GET', rollbackPath)
  assert.equal(rolledBack.status, 'DRAFT')
  assert.equal(rolledBack.number, null)
  assert.equal(rolledBack.version, rollbackDraft.version)
  assert.deepEqual(await api(requesterContext, 'GET', rollbackPath + '/history'), historyBefore)
  assert.deepEqual(await api(requesterContext, 'GET', rollbackPath + '/sla'), [])
  await control('cross-tenant-fk ' + ticket + ' ' + blueMember)
  await checkpoint('测试注入 Outbox 写入故障后状态、版本、编号、历史和 SLA 同时回滚，真实复合外键拒绝跨租户评论')

  const get = (path, context = ownerContext) => () => api(context, 'GET', path)
  async function measure(name, calls, concurrency = 2) {
    let next = 0
    let errors = 0
    const latencies = []
    const started = performance.now()
    await Promise.all(Array.from({ length: concurrency }, async () => {
      for (let index; (index = next++) < calls.length; ) {
        const begin = performance.now()
        try { await calls[index]() } catch { errors++ }
        latencies.push(performance.now() - begin)
      }
    }))
    const duration = performance.now() - started
    latencies.sort((a, b) => a - b)
    const point = pct => latencies[Math.ceil(latencies.length * pct) - 1]
    metrics.push({ name, requests: calls.length, concurrency, errors, durationMs: duration,
      successfulPerSecond: (calls.length - errors) * 1000 / duration,
      meanMs: latencies.reduce((sum, item) => sum + item, 0) / latencies.length,
      p50Ms: point(0.5), p95Ms: point(0.95), p99Ms: point(0.99) })
  }
  const pagination = aApi + '/tickets?scope=queue&limit=2'
  await measure('ticket-page', Array(8).fill(get(pagination)))
  await measure('sla-risk', Array(8).fill(get(pagination + '&slaRisk=AT_RISK')))
  await measure('unread', Array(8).fill(get(aApi + '/notifications/unread-count', agentContext)))
  await measure('analytics-summary', Array(8).fill(get(aApi + '/analytics/summary?' + range)))
  const workload = []
  await measure('ticket-create', [3, 4].map(index => async () =>
    workload.push(await api(requesterContext, 'POST', aApi + '/tickets', payload(index), 201))))
  if (workload.length) await measure('ticket-submit', workload.map(draft => () =>
    command(requesterContext, aApi + '/tickets/' + draft.id, 'SUBMIT')), workload.length)
  await writeFile(join(run, 'performance.json'), JSON.stringify({ dataset: {
    syntheticTenants: 2, syntheticAccounts: 4, submittedTicketsInNewTenant: 3 + workload.length },
    metrics }, null, 2))
  assert.ok(metrics.every(item => item.errors === 0))
  await control(['plans', a.id, ticket, agentMember, category.id].join(' '))
  await checkpoint('真实 MySQL 的九个生产 Mapper 查询计划和有限并发 HTTP 样本已记录')

  stage = 'permission revocation and logout'
  await api(ownerContext, 'PUT', aApi + '/members/' + dispatcherMember + '/roles',
    { roleCodes: ['REQUESTER'], reason: 'Phase 6 synthetic role revocation' })
  await api(dispatcherContext, 'GET', ticketApi, undefined, 404)
  await button(requester, '退出登录')
  await button(requester.getByRole('dialog'), '退出登录')
  await requester.getByRole('heading', { name: '登录 CaseCircuit', exact: true }).waitFor()
  }
  assert.equal(externalOrigins.size, 0, 'Unexpected browser application origin')
  await checkpoint('租户切换后通知和工单隔离，退出后返回登录，未观察到外部页面请求')
  passed = true
  console.log('PASS browser')
} catch (error) {
  for (const [index, context] of (browser?.contexts() ?? []).entries()) {
    const [page] = context.pages()
    if (page) await page.screenshot({ path: join(run, 'failure-' + index + '.png'), fullPage: true }).catch(() => {})
  }
  console.log('STOP browser ' + stage + ' - ' + error.message.split('\n')[0])
  process.exitCode = 1
} finally {
  await browser?.close()
  const remaining = [...processes]
  await Promise.allSettled(remaining.map(child => child.pid ? closeWorker({ child }, true) : Promise.resolve()))
  if (phaseSeven) {
    const activeProcesses = remaining.filter(child => child.pid && child.exitCode === null && child.signalCode === null).length
    await writeFile(join(run, 'application-process-cleanup.json'), JSON.stringify({ activeProcesses }))
  }
  secret?.fill(0)
  await writeFile(join(run, 'checkpoints.json'), JSON.stringify({ edge: browser?.version(), database: 'MySQL 9.7.2 TLS runtime account',
    scanning: 'normal scanner selection', externalRequestOrigins: externalOrigins.size, stage, suffix, passed, evidence }, null, 2))
}
