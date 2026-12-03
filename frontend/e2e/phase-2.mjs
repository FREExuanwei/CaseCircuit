import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { spawn } from 'node:child_process'
import { mkdir, open, readFile, writeFile } from 'node:fs/promises'
import { createServer } from 'node:net'
import { delimiter, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { setTimeout as delay } from 'node:timers/promises'
import { chromium } from 'playwright'

const project = fileURLToPath(new URL('../../', import.meta.url))
const frontend = join(project, 'frontend')
const backend = join(project, 'backend')
const run = join(project, '.integration', 'phase-2-' + Date.now())
await mkdir(run, { recursive: true })
const evidence = []
const processes = new Set()

async function port() {
  const listener = createServer()
  await new Promise((resolve, reject) => listener.once('error', reject).listen(0, '127.0.0.1', resolve))
  const { port: chosen } = listener.address()
  await new Promise((resolve, reject) => listener.close(error => error ? reject(error) : resolve()))
  return chosen
}

async function start(name, executable, args, cwd, env = process.env) {
  const output = await open(join(run, name + '.log'), 'w')
  const child = spawn(executable, args, { cwd, env, stdio: ['ignore', output.fd, output.fd], windowsHide: true })
  await output.close()
  processes.add(child)
  child.on('error', error => console.error(name, error.message))
  child.on('exit', () => processes.delete(child))
  return child
}

async function waitFor(description, condition) {
  const expires = Date.now() + 30_000
  while (Date.now() < expires) {
    const value = await condition().catch(() => undefined)
    if (value) return value
    await delay(125)
  }
  throw new Error('Timed out: ' + description)
}

async function visible(locator) { await locator.waitFor({ state: 'visible' }) }
async function button(page, name) { await page.getByRole('button', { name, exact: true }).click() }
async function heading(page, name) { await visible(page.getByRole('heading', { name, exact: true })) }
async function checkpoint(name, page, file) {
  evidence.push(name)
  console.log(name)
  if (page && file) await page.screenshot({ path: join(run, file), fullPage: true, animations: 'disabled' })
}

const suffix = randomUUID().slice(0, 8)
const password = 'Synthetic browser passphrase 26'
const ownerAddress = 'owner-' + suffix + '@example.test'
const memberAddress = 'member-' + suffix + '@example.test'
const classpath = [
  join(backend, 'target', 'test-classes'),
  join(backend, 'target', 'classes'),
  (await readFile(join(backend, 'target', 'phase2-test-classpath.txt'), 'utf8')).trim(),
].join(delimiter)

let browser
try {
  const previewPort = await port()
  const origin = 'http://127.0.0.1:' + previewPort
  await start('backend', process.env.CASECIRCUIT_JAVA || 'java',
    ['-cp', classpath, 'com.casecircuit.PhaseTwoBrowserApplication', origin], backend)
  const apiPort = await waitFor('embedded server', async () =>
    /Tomcat started on port (\d+)/.exec(await readFile(join(run, 'backend.log'), 'utf8'))?.[1])
  await start('preview', process.execPath,
    ['node_modules/vite/bin/vite.js', 'preview', '--host', '127.0.0.1', '--port', String(previewPort), '--strictPort'],
    frontend, { ...process.env, CASECIRCUIT_API_PROXY: 'http://127.0.0.1:' + apiPort })
  await waitFor('same-origin API readiness', async () =>
    (await fetch(origin + '/api/v1/health', { signal: AbortSignal.timeout(1200) })).ok)

  browser = await chromium.launch({ channel: 'msedge', headless: true })
  console.log('Edge', browser.version())
  const desktop = await browser.newContext({ viewport: { width: 1440, height: 900 }, baseURL: origin })
  const mobile = await browser.newContext({ viewport: { width: 390, height: 844 }, baseURL: origin })
  const owner = await desktop.newPage()
  const member = await mobile.newPage()
  owner.setDefaultTimeout(8_000)
  member.setDefaultTimeout(8_000)

  async function register(page, email, name) {
    await page.goto('/register')
    await page.getByLabel('邮箱', { exact: true }).fill(email)
    await page.getByLabel('显示名称', { exact: true }).fill(name)
    await page.getByLabel('密码', { exact: true }).fill(password)
    await button(page, '创建账户')
    await heading(page, '登录 CaseCircuit')
    await visible(page.getByText('账户已创建，请登录。', { exact: true }))
  }

  async function login(page, email, secret = password) {
    await page.getByLabel('邮箱', { exact: true }).fill(email)
    await page.getByLabel('密码', { exact: true }).fill(secret)
    await button(page, '登录')
  }

  async function createOrganization(page, name, slug) {
    await button(page, '创建组织')
    const dialog = page.getByRole('dialog')
    await dialog.getByLabel('组织名称').fill(name)
    await dialog.getByLabel('组织标识').fill(slug)
    await dialog.getByRole('button', { name: '创建组织', exact: true }).click()
    await heading(page, name)
    return new URL(page.url()).pathname
  }

  async function invite(page, path) {
    await page.goto(path + '/admin/members')
    await heading(page, '成员管理')
    await page.getByLabel('受邀邮箱').fill(memberAddress)
    await button(page, '生成邀请码')
    const code = await page.getByLabel('请将此一次性邀请码交给受邀人。').inputValue()
    assert.match(code, /^[\w-]{43}$/)
    await button(page, '隐藏邀请码')
    return code
  }

  async function joinOrganization(page, code, name) {
    await page.goto('/join')
    await page.getByLabel('邀请码').fill(code)
    await button(page, '加入组织')
    await heading(page, name)
  }

  await register(owner, ownerAddress, 'Browser Owner')
  await login(owner, ownerAddress, 'Incorrect password 2026')
  await visible(owner.getByText('邮箱或密码错误，或账户不可用。', { exact: true }))
  await checkpoint('登录错误由真实 API 返回', owner, '01-login-error-dark.png')
  await login(owner, ownerAddress)
  await heading(owner, '我的组织')
  const a = await createOrganization(owner, 'Northstar Lab', 'northstar-' + suffix)
  await owner.goto('/organizations')
  const b = await createOrganization(owner, 'Blue Harbor Studio', 'blue-harbor-' + suffix)
  await checkpoint('登录成功，创建两家组织')

  const inviteA = await invite(owner, a)
  const inviteB = await invite(owner, b)
  await register(member, memberAddress, 'Browser Member')
  await login(member, memberAddress)
  await heading(member, '我的组织')
  await joinOrganization(member, inviteA, 'Northstar Lab')
  await joinOrganization(member, inviteB, 'Blue Harbor Studio')
  assert.equal(await member.getByRole('link', { name: '成员管理', exact: true }).count(), 0)
  await member.getByLabel('切换组织').selectOption(a.split('/').at(-1))
  await heading(member, 'Northstar Lab')
  await member.reload()
  await heading(member, 'Northstar Lab')
  assert.ok(await member.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
  await checkpoint('手机视口完成双组织切换、刷新和 Requester 权限显示', member, '02-org-mobile-dark.png')

  await owner.goto(a + '/admin/members')
  const memberRow = owner.getByRole('listitem').filter({ hasText: 'Browser Member' })
  await memberRow.getByRole('button', { name: '编辑角色', exact: true }).click()
  let dialog = owner.getByRole('dialog')
  await dialog.getByRole('checkbox', { name: '组织管理员' }).check()
  await dialog.getByLabel('变更理由').fill('Browser acceptance grant')
  await dialog.getByRole('button', { name: '确认编辑角色' }).click()
  await visible(owner.getByText('成员信息已更新。', { exact: true }))

  await member.reload()
  await heading(member, 'Northstar Lab')
  await member.getByRole('link', { name: '角色与权限', exact: true }).click()
  await heading(member, '角色与权限')
  await member.locator('summary').filter({ hasText: '组织管理员' }).click()
  await visible(member.getByText('members.manage', { exact: true }).first())
  await button(member, '切换浅色主题')
  await member.reload()
  await heading(member, '角色与权限')
  assert.equal(await member.locator('html').getAttribute('data-theme'), 'light')
  await checkpoint('管理员权限与浅色主题刷新保留', member, '03-roles-mobile-light.png')

  await memberRow.getByRole('button', { name: '编辑角色', exact: true }).click()
  dialog = owner.getByRole('dialog')
  await dialog.getByRole('checkbox', { name: '组织管理员' }).uncheck()
  await dialog.getByLabel('变更理由').fill('Browser acceptance revoke')
  await dialog.getByRole('button', { name: '确认编辑角色' }).click()
  await dialog.waitFor({ state: 'hidden' })
  await member.reload()
  await visible(member.getByText('当前角色没有查看角色目录的权限。', { exact: true }))
  await member.getByLabel('切换组织').selectOption(b.split('/').at(-1))
  await heading(member, 'Blue Harbor Studio')
  assert.equal(await member.getByRole('link', { name: '角色与权限', exact: true }).count(), 0)
  await checkpoint('角色撤销后旧管理路由不可访问，切换未继承前一租户权限')

  await member.route('**/api/v1/auth/session', route => route.abort('failed'))
  await member.reload()
  await visible(member.getByText('无法连接 API，请检查服务后重试。', { exact: true }))
  await member.unroute('**/api/v1/auth/session')
  await button(member, '重试')
  await heading(member, 'Blue Harbor Studio')
  await button(member, '退出登录')
  await member.getByRole('dialog').getByRole('button', { name: '退出登录', exact: true }).click()
  await heading(member, '登录 CaseCircuit')
  await member.goto('/account')
  await heading(member, '登录 CaseCircuit')
  await checkpoint('网络中断恢复、主动退出及保护路由重新登录')

  await owner.goto('/account')
  await heading(owner, '个人中心')
  await checkpoint('桌面账户页面真实数据', owner, '04-account-desktop-dark.png')
  console.log('Evidence directory:', run)
} finally {
  await browser?.close()
  for (const child of processes) {
    if (child.pid && child.exitCode === null && child.signalCode === null) child.kill()
  }
  await writeFile(join(run, 'checkpoints.json'), JSON.stringify({ edge: browser?.version(), evidence }, null, 2))
}
