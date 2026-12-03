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
const run = join(project, '.integration', 'phase-3-' + Date.now())
const evidence = []
const processes = new Set()
const title = '实验室账号访问恢复'
const editedDescription = '账号无法访问测试资源，请检查实验室权限。'
const summary = '已修复实验室账号授权'
const note = '内部备注仅供有权成员查看'
const reply = '<strong>已开始检查账号授权。</strong>'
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

async function start(name, executable, args, cwd, env = process.env) {
  const log = await open(join(run, name + '.log'), 'w')
  try {
    const child = spawn(executable, args, { cwd, env, stdio: ['ignore', log.fd, log.fd], windowsHide: true })
    processes.add(child)
    child.once('exit', () => processes.delete(child))
    child.once('error', error => console.error(name, error.message))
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

async function api(context, method, path, data, status = 200) {
  const accepts = 'application/json, application/problem+json'
  const headers = { Accept: accepts }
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

let browser
let passed = false
try {
  await start('backend', process.env.CASECIRCUIT_JAVA || 'java',
    ['-cp', classpath, 'com.casecircuit.PhaseTwoBrowserApplication', origin], backend)
  const apiPort = await waitFor('isolated H2 backend', async () =>
    /Tomcat started on port (\d+)/.exec(await readFile(join(run, 'backend.log'), 'utf8'))?.[1])
  await start('preview', process.execPath,
    ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', String(webPort), '--strictPort'],
    frontend, { ...process.env, CASECIRCUIT_API_PROXY: 'http://127.0.0.1:' + apiPort })
  await waitFor('Vite proxy', async () =>
    (await fetch(origin + basePath + '/health', { signal: AbortSignal.timeout(1200) })).ok)

  browser = await chromium.launch({ channel: 'msedge', headless: true })
  console.log('Edge', browser.version())
  const desktop = { baseURL: origin, viewport: { width: 1440, height: 900 } }
  const owner = await browser.newContext(desktop)
  const requesterContext = await browser.newContext({ baseURL: origin, viewport: { width: 390, height: 844 } })
  const dispatchContext = await browser.newContext(desktop)
  const agentContext = await browser.newContext(desktop)
  const ownerInfo = account('owner', '合成组织所有者')
  const requesterInfo = account('requester', '合成请求者')
  const dispatchInfo = account('dispatcher', '合成调度员')
  const agentInfo = account('agent', '合成处理人员')
  for (const [context, user] of [[owner, ownerInfo], [requesterContext, requesterInfo],
    [dispatchContext, dispatchInfo], [agentContext, agentInfo]]) {
    await register(context, user)
  }
  await api(owner, 'POST', '/auth/login', { email: ownerInfo.email, password })
  const a = await api(owner, 'POST', '/tenants', { name: 'Northstar Lab', slug: 'north-' + suffix, reportZone: 'UTC' }, 201)
  const b = await api(owner, 'POST', '/tenants', { name: 'Blue Harbor Studio', slug: 'blue-' + suffix, reportZone: 'UTC' }, 201)
  const aApi = '/tenants/' + a.id
  const bApi = '/tenants/' + b.id
  const aWeb = '/t/' + a.id
  const bWeb = '/t/' + b.id
  await api(owner, 'POST', aApi + '/categories', { code: 'ACCOUNT', name: '账号服务' }, 201)
  const requester = await requesterContext.newPage()
  const dispatcher = await dispatchContext.newPage()
  const agent = await agentContext.newPage()
  for (const [page, user] of [[requester, requesterInfo], [dispatcher, dispatchInfo], [agent, agentInfo]]) {
    page.setDefaultTimeout(10_000)
    await loginBrowser(page, user)
  }
  await joinTenant(owner, requesterContext, requesterInfo, aApi)
  await joinTenant(owner, requesterContext, requesterInfo, bApi)
  await joinTenant(owner, dispatchContext, dispatchInfo, aApi, 'DISPATCHER')
  await joinTenant(owner, agentContext, agentInfo, aApi, 'AGENT')
  await requester.goto(bWeb)
  await requester.getByLabel('切换组织').selectOption(a.id)
  await requester.waitForURL('**' + aWeb)
  await checkpoint('请求者登录，在两个已加入的组织间切换')

  await requester.goto(aWeb + '/tickets/new')
  await requester.getByLabel('标题', { exact: true }).fill(title)
  await requester.getByLabel('详细描述', { exact: true }).fill('账号无法访问测试资源，请检查权限。')
  await chooseLabeledOption(requester, '分类', '账号服务')
  await checkpoint('请求表单在 390px 移动端使用真实分类', requester, '01-new-mobile-dark.png')
  await requester.getByRole('button', { name: '保存草稿', exact: true }).click()
  await requester.waitForURL(new RegExp(aWeb + '/tickets/[0-9a-f-]{36}$'))
  const detail = new URL(requester.url()).pathname
  const ticket = detail.split('/').at(-1)
  const ticketApi = aApi + '/tickets/' + ticket
  assert.equal((await api(requesterContext, 'GET', ticketApi)).status, 'DRAFT')
  await requester.getByRole('link', { name: '正式提交', exact: true }).click()
  await requester.getByLabel('详细描述', { exact: true }).fill(editedDescription)
  await requester.getByRole('button', { name: '正式提交', exact: true }).click()
  await requester.waitForURL('**' + detail)
  const submitted = await api(requesterContext, 'GET', ticketApi)
  assert.equal(submitted.status, 'SUBMITTED')
  assert.equal(submitted.description, editedDescription)
  assert.match(submitted.number, /^CC-\d{6,}$/)
  await checkpoint('请求者保存和编辑草稿后正式提交，后端分配租户工单编号')

  await dispatcher.goto(aWeb + '/tickets/queue')
  await dispatcher.getByLabel('关键词', { exact: true }).fill('实验室账号')
  const filtered = dispatcher.waitForResponse(response => {
    const url = new URL(response.url())
    return url.pathname === basePath + aApi + '/tickets' && url.searchParams.get('q') === '实验室账号' && response.ok()
  })
  await dispatcher.getByRole('button', { name: '应用筛选', exact: true }).click()
  await filtered
  await dispatcher.getByText(title, { exact: true }).waitFor()
  await dispatcher.getByText(title, { exact: true }).click()
  await dispatcher.waitForURL('**' + detail)
  await dispatcher.getByRole('button', { name: '分派工单', exact: true }).click()
  await chooseLabeledOption(dispatcher, '处理人员', agentInfo.displayName)
  const assignDialog = dispatcher.getByRole('dialog')
  await assignDialog.getByRole('button', { name: /确认|分派/u }).click()
  await waitFor('assignment', async () => (await api(dispatchContext, 'GET', ticketApi)).status === 'ASSIGNED')
  await checkpoint('调度员使用服务器关键词筛选查询工单，并分派给有效处理人员', dispatcher, '02-assigned-desktop-dark.png')

  await agent.goto(aWeb + '/tickets/assigned')
  await agent.getByText(title, { exact: true }).click()
  await agent.waitForURL('**' + detail)
  await agent.getByRole('button', { name: '开始处理', exact: true }).click()
  await waitFor('in progress', async () => (await api(agentContext, 'GET', ticketApi)).status === 'IN_PROGRESS')
  for (const [visibility, body] of [['内部备注', note], ['公开回复', reply]]) {
    await chooseLabeledOption(agent, '可见范围', visibility)
    await agent.getByLabel('回复内容', { exact: true }).fill(body)
    await agent.getByRole('button', { name: '发布回复', exact: true }).click()
    await agent.getByText(body, { exact: true }).waitFor()
  }
  await agent.getByRole('button', { name: '提交处理结果', exact: true }).click()
  const resolveDialog = agent.getByRole('dialog')
  await resolveDialog.getByRole('textbox').fill(summary)
  await resolveDialog.getByRole('button', { name: /确认|提交/u }).click()
  await waitFor('resolution', async () => (await api(agentContext, 'GET', ticketApi)).status === 'RESOLVED')
  await checkpoint('处理人员从待处理列表开始处理并提交结果，公开回复与内部备注分离')

  await requester.reload()
  await requester.getByText(summary, { exact: true }).waitFor()
  await requester.getByText(reply, { exact: true }).waitFor()
  assert.equal(await requester.getByText(note, { exact: true }).count(), 0)
  assert.equal(await requester.getByRole('button', { name: '分派工单', exact: true }).count(), 0)
  assert.equal(await requester.getByRole('button', { name: '开始处理', exact: true }).count(), 0)
  await requester.getByRole('button', { name: '确认解决并关闭', exact: true }).click()
  await requester.getByRole('dialog').getByRole('button', { name: '确认关闭', exact: true }).click()
  await waitFor('closure', async () => (await api(requesterContext, 'GET', ticketApi)).status === 'CLOSED')
  await requester.getByRole('button', { name: '切换浅色主题', exact: true }).click()
  await requester.reload()
  await requester.getByText(summary, { exact: true }).waitFor()
  assert.equal(await requester.locator('html').getAttribute('data-theme'), 'light')
  assert.ok(await requester.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
  await checkpoint('请求者刷新后查看处理结果与历史，关闭工单，浅色主题保持且移动端无页面溢出',
    requester, '03-closed-mobile-light.png')

  await requester.getByLabel('切换组织').selectOption(b.id)
  await requester.waitForURL('**' + bWeb + '**')
  await requester.goto(bWeb + '/tickets/mine')
  await api(requesterContext, 'GET', bApi + '/tickets/' + ticket, undefined, 404)
  assert.equal(await requester.getByText(title, { exact: true }).count(), 0)
  const foreignDetail = requester.waitForResponse(response =>
    response.url().endsWith(bApi + '/tickets/' + ticket) && response.status() === 404)
  await requester.goto(bWeb + '/tickets/' + ticket)
  await foreignDetail
  await checkpoint('组织切换后前一组织记录不再显示，目标组织拒绝旧工单 ID')

  await dispatcher.route('**' + aApi + '/tickets?**', route => route.abort('failed'))
  await dispatcher.goto(aWeb + '/tickets/queue')
  await dispatcher.getByRole('button', { name: /重试/u }).waitFor()
  await dispatcher.unroute('**' + aApi + '/tickets?**')
  await dispatcher.getByRole('button', { name: /重试/u }).click()
  await dispatcher.getByText(title, { exact: true }).waitFor()
  await checkpoint('工单列表能显示网络失败并从真实 API 重试恢复')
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
  await writeFile(join(run, 'checkpoints.json'), JSON.stringify({ edge: browser?.version(), database: 'isolated H2', passed, evidence }, null, 2))
}
