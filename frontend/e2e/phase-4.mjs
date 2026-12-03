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
const run = join(project, '.integration', 'phase-4-' + Date.now())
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

async function version(context, path) {
  const response = await context.request.get(basePath + path)
  assert.equal(response.status(), 200)
  return response.headers().etag
}

const title = '实验室服务需要恢复'
const categoryName = '实验室系统服务'
const policyName = '实验室服务 P3'
const theme = (page, next) => page.getByRole('button', { name: '切换' + next + '主题', exact: true }).click()
const button = (page, name) => page.getByRole('button', { name, exact: true }).click()
const details = page => page.getByRole('region', { name: '工单时效', exact: true })
const backendEnv = Object.fromEntries(Object.entries(process.env).filter(([name]) =>
  !/^(SPRING_|CASECIRCUIT_|MYSQL_|JAVA_TOOL_OPTIONS$|JDK_JAVA_OPTIONS$|_JAVA_OPTIONS$)/i.test(name)))
const externalOrigins = new Set()
let browser
let passed = false
try {
  const clockDriver = await start('backend', process.env.CASECIRCUIT_JAVA || 'java',
    ['-cp', classpath, 'com.casecircuit.PhaseFourBrowserApplication', origin], backend, backendEnv, true)
  const apiPort = await waitFor('isolated H2 backend', async () =>
    /Tomcat started on port (\d+)/.exec(await readFile(join(run, 'backend.log'), 'utf8'))?.[1])
  let instruction = 0
  async function tick(seconds) {
    const token = String(++instruction)
    await new Promise((resolve, reject) => clockDriver.stdin.write(token + ' ' + seconds + '\n', error => error ? reject(error) : resolve()))
    return waitFor('isolated clock acknowledgment', async () => {
      const log = await readFile(join(run, 'backend.log'), 'utf8')
      return log.split(/\r?\n/).find(line => line.startsWith('CASE_BROWSER_TIME ' + token + ' '))?.split(' ')[2]
    })
  }
  await start('preview', process.execPath,
    ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', String(webPort), '--strictPort'],
    frontend, { ...process.env, CASECIRCUIT_API_PROXY: 'http://127.0.0.1:' + apiPort })
  await waitFor('Vite proxy', async () =>
    (await fetch(origin + basePath + '/health', { signal: AbortSignal.timeout(1200) })).ok)

  browser = await chromium.launch({ channel: 'msedge', headless: true, args: ['--disable-background-networking'] })
  console.log('Edge', browser.version())
  const desktop = { baseURL: origin, viewport: { width: 1440, height: 900 } }
  const ownerContext = await browser.newContext(desktop)
  const requesterContext = await browser.newContext({ baseURL: origin, viewport: { width: 390, height: 844 } })
  const dispatchContext = await browser.newContext(desktop)
  const agentContext = await browser.newContext(desktop)
  for (const context of [ownerContext, requesterContext, dispatchContext, agentContext]) {
    await context.route('**/*', route => {
      const url = new URL(route.request().url())
      if (!['http:', 'https:'].includes(url.protocol) || url.origin === origin) return route.continue()
      externalOrigins.add(url.origin)
      return route.abort('blockedbyclient')
    })
  }
  const ownerInfo = account('owner', '合成组织所有者')
  const requesterInfo = account('requester', '合成请求者')
  const dispatchInfo = account('dispatcher', '合成调度员')
  const agentInfo = account('agent', '合成处理人员')
  for (const [context, user] of [[ownerContext, ownerInfo], [requesterContext, requesterInfo],
    [dispatchContext, dispatchInfo], [agentContext, agentInfo]]) await register(context, user)
  const [owner, requester, dispatcher, agent] = await Promise.all([ownerContext, requesterContext, dispatchContext, agentContext]
    .map(context => context.newPage()))
  for (const [page, user] of [[owner, ownerInfo], [requester, requesterInfo], [dispatcher, dispatchInfo], [agent, agentInfo]]) {
    page.setDefaultTimeout(12_000)
    await loginBrowser(page, user)
  }
  const a = await api(ownerContext, 'POST', '/tenants', { name: 'Northstar Lab', slug: 'north-' + suffix, reportZone: 'UTC' }, 201)
  const b = await api(ownerContext, 'POST', '/tenants', { name: 'Blue Harbor Studio', slug: 'blue-' + suffix, reportZone: 'UTC' }, 201)
  const aApi = '/tenants/' + a.id
  const bApi = '/tenants/' + b.id
  const aWeb = '/t/' + a.id
  const bWeb = '/t/' + b.id
  await api(ownerContext, 'POST', aApi + '/categories', { code: 'ACCOUNT', name: categoryName }, 201)
  await joinTenant(ownerContext, requesterContext, requesterInfo, aApi)
  await joinTenant(ownerContext, requesterContext, requesterInfo, bApi)
  await joinTenant(ownerContext, dispatchContext, dispatchInfo, aApi, 'DISPATCHER')
  await joinTenant(ownerContext, agentContext, agentInfo, aApi, 'AGENT')

  await owner.setViewportSize({ width: 900, height: 1000 })
  await owner.goto(aWeb + '/admin/calendars')
  await button(owner, '新建日历')
  await owner.getByLabel('日历标识', { exact: true }).fill('lab-hours')
  await owner.getByLabel('时区', { exact: true }).fill('UTC')
  await button(owner, '添加周三时段')
  await owner.getByLabel('周三开始时间 1', { exact: true }).fill('08:00')
  await owner.getByLabel('周三结束时间 1', { exact: true }).fill('12:00')
  await button(owner, '添加周三时段')
  await owner.getByLabel('周三开始时间 2', { exact: true }).fill('13:00')
  await owner.getByLabel('周三结束时间 2', { exact: true }).fill('17:00')
  await button(owner, '添加例外日期')
  await owner.getByLabel('例外日期 1', { exact: true }).fill('2026-12-09')
  await owner.getByLabel('例外说明 1', { exact: true }).fill('合成实验室维护日')
  await button(owner, '发布日历版本')
  await owner.getByRole('dialog', { name: '确认发布日历版本' }).getByRole('button', { name: '确认发布', exact: true }).click()
  await owner.getByText(/lab-hours 的版本 1 已发布/u).waitFor()
  assert.ok(await owner.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
  await checkpoint('管理员在平板视口发布 UTC 多时段日历和日期例外', owner, '01-calendar-tablet-dark.png')

  await owner.setViewportSize(desktop.viewport)
  await owner.goto(aWeb + '/admin/sla')
  await owner.getByRole('button', { name: '编辑 P3 策略', exact: true }).press('Enter')
  await owner.getByLabel('策略名称', { exact: true }).fill(policyName)
  await chooseLabeledOption(owner, '工作日历版本', 'lab-hours · 版本 1 · UTC')
  await owner.getByLabel('首次响应预算（分钟）', { exact: true }).fill('10')
  await owner.getByLabel('解决预算（分钟）', { exact: true }).fill('30')
  await owner.getByLabel('预警阈值（%）', { exact: true }).fill('80')
  await button(owner, '发布策略版本')
  await owner.getByRole('dialog', { name: '确认发布策略版本' }).getByRole('button', { name: '确认发布', exact: true }).click()
  await owner.getByText(policyName + ' 的版本 2 已发布。', { exact: true }).waitFor()
  await checkpoint('管理员发布适用于 P3 的新策略并保留默认旧版本', owner, '02-policy-desktop-dark.png')

  await api(requesterContext, 'GET', aApi + '/sla-policies', undefined, 403)
  await requester.goto(bWeb)
  await requester.getByLabel('切换组织').selectOption(a.id)
  await requester.waitForURL('**' + aWeb)
  await requester.goto(aWeb + '/tickets/new')
  await requester.getByLabel('标题', { exact: true }).fill(title)
  await requester.getByLabel('详细描述', { exact: true }).fill('合成工单需要恢复实验室系统访问。')
  await chooseLabeledOption(requester, '分类', categoryName)
  await button(requester, '正式提交')
  await requester.waitForURL(new RegExp(aWeb + '/tickets/[0-9a-f-]{36}$'))
  const webDetail = new URL(requester.url()).pathname
  const ticket = webDetail.split('/').at(-1)
  const ticketApi = aApi + '/tickets/' + ticket
  const slaView = async context => await api(context, 'GET', ticketApi + '/sla')
  let [cycle] = await slaView(requesterContext)
  assert.equal(cycle.response.budgetMinutes, 10)
  assert.equal(cycle.resolution.budgetMinutes, 30)
  await details(requester).getByText('首次响应', { exact: true }).waitFor()

  await dispatcher.goto(webDetail)
  await button(dispatcher, '分派工单')
  await chooseLabeledOption(dispatcher, '处理人员', agentInfo.displayName)
  await button(dispatcher.getByRole('dialog'), '确认分派')
  await waitFor('assignment', async () => (await api(dispatchContext, 'GET', ticketApi)).status === 'ASSIGNED')
  await agent.goto(webDetail)
  await button(agent, '开始处理')
  await waitFor('started ticket', async () => (await api(agentContext, 'GET', ticketApi)).status === 'IN_PROGRESS')
  await tick(120)
  await agent.getByLabel('回复内容', { exact: true }).fill('已核对合成实验室账号。')
  await button(agent, '发布回复')
  await details(agent).getByText('已达标', { exact: true }).waitFor()
  cycle = await waitFor('committed first response', async () => {
    const [row] = await slaView(agentContext)
    return row.response.result === 'MET' && row
  })
  assert.equal(cycle.response.result, 'MET')
  assert.equal(cycle.response.workSeconds, 120)
  await checkpoint('请求者提交、调度员分派、处理人开工和首次公开回复触发 SLA')

  await tick(180)
  await button(agent, '等待反馈')
  let dialog = agent.getByRole('dialog')
  await dialog.getByLabel('理由', { exact: true }).fill('此旧版本操作应当被拒绝。')
  const stale = await version(agentContext, ticketApi)
  await api(agentContext, 'POST', ticketApi + '/transitions',
    { action: 'WAIT', reason: '另一个已授权会话先等待外部依赖', waitingReason: 'WAITING_EXTERNAL' }, 200, stale)
  const conflict = agent.waitForResponse(response => response.url().endsWith(ticketApi + '/transitions') && response.status() === 412)
  await button(dialog, '确认等待')
  await conflict
  await button(dialog, '刷新工单')
  await button(agent, '继续处理')
  await waitFor('external wait resumed', async () => (await api(agentContext, 'GET', ticketApi)).status === 'IN_PROGRESS')
  await checkpoint('同工单旧 ETag 返回 412，界面要求刷新后重做操作')

  await button(agent, '等待反馈')
  dialog = agent.getByRole('dialog')
  await dialog.getByLabel('等待原因', { exact: true }).selectOption('WAITING_REQUESTER')
  await dialog.getByLabel('理由', { exact: true }).fill('请补充合成的受影响模块。')
  await button(dialog, '确认等待')
  await details(agent).getByText('已暂停', { exact: true }).waitFor()
  const paused = (await slaView(agentContext))[0].resolution
  assert.equal(paused.workSeconds, 300)
  await tick(600)
  await requester.reload()
  await details(requester).getByText('已暂停', { exact: true }).waitFor()
  assert.equal((await slaView(requesterContext))[0].resolution.remainingSeconds, paused.remainingSeconds)
  assert.ok(await requester.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
  await checkpoint('等待请求者暂停解决计时，刷新后剩余工作时间保持不变', requester, '03-paused-mobile-dark.png')

  await button(agent, '继续处理')
  await waitFor('resumed solution deadline', async () => {
    const active = (await slaView(agentContext))[0].resolution
    return !active.pausedAt && active.dueAt === '2026-12-02T10:40:00Z'
  })
  await tick(1140)
  await dispatcher.goto(aWeb + '/tickets/queue?slaRisk=AT_RISK&sort=slaDueAsc')
  await dispatcher.getByText(title, { exact: true }).waitFor()
  await dispatcher.getByText('临近超时', { exact: true }).last().waitFor()
  assert.equal((await api(dispatchContext, 'GET', aApi + '/tickets?scope=queue&slaRisk=AT_RISK'))[0].id, ticket)
  await checkpoint('恢复后按剩余预算重新确定截止，服务端筛选显示临近超时')

  await tick(361)
  await agent.reload()
  await details(agent).getByText('已超时', { exact: true }).waitFor()
  assert.equal((await slaView(agentContext))[0].resolution.breachedAt, '2026-12-02T10:40:00Z')
  await button(agent, '提交处理结果')
  dialog = agent.getByRole('dialog')
  await dialog.getByLabel('处理结果', { exact: true }).fill('已恢复合成实验室系统访问。')
  await button(dialog, '提交处理结果')
  await waitFor('resolution', async () => (await api(agentContext, 'GET', ticketApi)).status === 'RESOLVED')
  await requester.reload()
  await button(requester, '确认解决并关闭')
  await button(requester.getByRole('dialog'), '确认关闭')
  await waitFor('closure', async () => (await api(requesterContext, 'GET', ticketApi)).status === 'CLOSED')
  await button(requester, '重新打开')
  dialog = requester.getByRole('dialog')
  await dialog.getByLabel('理由', { exact: true }).fill('合成故障再次出现。')
  await button(dialog, '确认重开')
  await details(requester).getByText('第 2 轮', { exact: true }).waitFor()
  await details(requester).getByText('第 1 轮', { exact: true }).click()
  await details(requester).getByText('未达标', { exact: true }).waitFor()
  const cycles = await slaView(requesterContext)
  assert.equal(cycles[0].cycleNo, 2)
  assert.equal(cycles[0].response, null)
  assert.equal(cycles[1].resolution.result, 'BREACHED')
  await theme(requester, '浅色')
  await requester.reload()
  assert.equal(await requester.locator('html').getAttribute('data-theme'), 'light')
  await details(requester).getByText('第 2 轮', { exact: true }).waitFor()
  await details(requester).getByText('第 1 轮', { exact: true }).click()
  assert.ok(await requester.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
  await checkpoint('后台探测真实超时，结案后重开启用第二轮并保留首轮结果', requester, '04-reopened-mobile-light.png')

  const fail = '**' + ticketApi + '/sla?**'
  await requester.route(fail, route => route.abort('failed'))
  await requester.reload()
  await details(requester).getByRole('button', { name: '重试', exact: true }).waitFor()
  await requester.unroute(fail)
  await button(details(requester), '重试')
  await details(requester).getByText('第 2 轮', { exact: true }).waitFor()
  await requester.getByLabel('切换组织').selectOption(b.id)
  await requester.waitForURL('**' + bWeb + '**')
  await api(requesterContext, 'GET', bApi + '/tickets/' + ticket + '/sla', undefined, 404)
  assert.equal(await requester.getByRole('link', { name: 'SLA 策略', exact: true }).count(), 0)
  assert.equal(await requester.getByText(title, { exact: true }).count(), 0)
  await checkpoint('时效请求错误可重试，跨租户请求被拒且旧数据不残留')
  assert.equal(externalOrigins.size, 0, 'The test app made an external browser request')
  passed = true
  console.log('Evidence directory:', run)
} catch (error) {
  if (browser) {
    for (const [index, context] of browser.contexts().entries()) {
      const [page] = context.pages()
      if (page) await page.screenshot({ path: join(run, 'failure-' + index + '.png'), fullPage: true }).catch(() => {})
    }
  }
  throw error
} finally {
  await browser?.close()
  for (const child of processes) if (child.pid && child.exitCode === null && child.signalCode === null) child.kill()
  await writeFile(join(run, 'checkpoints.json'),
    JSON.stringify({ edge: browser?.version(), database: 'isolated H2', clock: 'test process stdin',
      externalRequestOrigins: externalOrigins.size, passed, evidence }, null, 2))
}
