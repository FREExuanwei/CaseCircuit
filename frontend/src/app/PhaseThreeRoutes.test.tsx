import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { AxiosError } from 'axios'
import type { InternalAxiosRequestConfig } from 'axios'
import { MemoryRouter, useLocation } from 'react-router'
import { afterEach, beforeAll, expect, it, vi } from 'vitest'
import { api } from '../shared/api/client'
import { prepareWorkspaceRoutes } from '../test/prepareWorkspaceRoutes'
import { App } from './App'

const originalAdapter = api.defaults.adapter
beforeAll(prepareWorkspaceRoutes)
const org = { id: 'first', slug: 'north', name: '北区服务台', reportZone: 'Asia/Shanghai', status: 'ACTIVE' }
const second = { ...org, id: 'second', slug: 'south', name: '南区服务台' }
const user = { id: 'one', displayName: '示例请求人', email: 'user@example.test', status: 'ACTIVE' }
const category = { id: 'category-1', code: 'ACCESS', name: '账号权限', active: true }
const ticket = {
  id: 'ticket-1', number: 'CC-000014', title: '访问研发资料', description: '已核准的资料访问申请。',
  status: 'SUBMITTED', priority: 'P2', categoryId: category.id, categoryName: category.name,
  requesterMembershipId: 'requester', requesterDisplayName: '示例请求人',
  createdAt: '2026-12-01T10:00:00Z', updatedAt: '2026-12-01T10:00:00Z', version: 2,
}
const basePermissions = ['tenant.read', 'ticket.create', 'ticket.draft.edit', 'category.read', 'ticket.read.self']
const actions = { allowedActions: [], assignable: false, canEditDraft: false, canTriage: false,
  canCommentPublic: true, canCommentInternal: false, version: ticket.version }

type Reply = { data: unknown; nextCursor?: string; etag?: string; status?: number; code?: string }
type Handler = (url: URL, config: InternalAxiosRequestConfig) => Reply | Promise<Reply>

afterEach(() => { api.defaults.adapter = originalAdapter })

function TestLocation() {
  const location = useLocation()
  return <span data-testid="navigation-notice" hidden>{location.state?.notice ?? ''}</span>
}

function open(path: string, handler: Handler, permissionCodes = basePermissions, notice?: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  const routes: Record<string, () => Reply> = {
    '/auth/session': () => ({ data: { user, platformAdmin: false } }),
    '/auth/csrf': () => ({ data: { headerName: 'X-CSRF-TOKEN', token: 'test-token' } }),
    '/tenants': () => ({ data: [org, second] }),
    '/tenants/first/me': () => ({ data: { membershipId: 'requester', roleCodes: ['REQUESTER'], permissionCodes } }),
    '/tenants/second/me': () => ({ data: { membershipId: 'other', roleCodes: ['REQUESTER'], permissionCodes } }),
    '/tenants/first': () => ({ data: org }),
    '/tenants/second': () => ({ data: second }),
  }
  api.defaults.adapter = async config => {
    const url = new URL(config.url ?? '', 'https://example.test')
    const reply = await (routes[url.pathname]?.() ?? handler(url, config))
    const response = {
      data: { data: reply.data, meta: { requestId: 'phase-3-test', nextCursor: reply.nextCursor } },
      status: reply.status ?? 200, statusText: 'OK', headers: { etag: reply.etag }, config,
    }
    if (reply.code) throw new AxiosError('Request failed', 'ERR_BAD_REQUEST', config, undefined, {
      ...response, data: { code: reply.code, requestId: 'phase-3-test' },
    })
    return response
  }
  render(<QueryClientProvider client={client}>
    <MemoryRouter initialEntries={[{ pathname: path, state: notice ? { notice } : null }]}><App /><TestLocation /></MemoryRouter>
  </QueryClientProvider>)
  return client
}

it('requests searching, status and dates from the server and follows its page cursor', async () => {
  const requests: URL[] = []
  open('/t/first/tickets/mine', url => {
    if (url.pathname.endsWith('/categories')) return { data: [category] }
    requests.push(url)
    return url.searchParams.has('cursor') ? { data: [{ ...ticket, id: 'next', title: '续页工单' }] }
      : { data: [ticket], nextCursor: 'server-next' }
  })
  expect(await screen.findByRole('link', { name: '访问研发资料' })).toBeTruthy()
  expect(screen.queryByRole('link', { name: '工单管理' })).toBeNull()
  fireEvent.change(screen.getByLabelText('关键词'), { target: { value: '研发' } })
  fireEvent.change(screen.getByLabelText('状态'), { target: { value: 'SUBMITTED' } })
  fireEvent.change(screen.getByLabelText('创建起日'), { target: { value: '2026-12-01' } })
  fireEvent.click(screen.getByRole('button', { name: '应用筛选' }))
  await waitFor(() => expect(requests.some(url => url.searchParams.get('q') === '研发'
    && url.searchParams.get('status') === 'SUBMITTED' && url.searchParams.get('createdFrom') === '2026-12-01')).toBe(true))
  fireEvent.click(await screen.findByRole('button', { name: '加载更多' }))
  expect(await screen.findByRole('link', { name: '续页工单' })).toBeTruthy()
  expect(requests.at(-1)?.searchParams.get('cursor')).toBe('server-next')
})

it('validates the create form and submits a draft with its returned entity tag', async () => {
  const writes = vi.fn()
  open('/t/first/tickets/new', (url, config) => {
    if (url.pathname.endsWith('/categories')) return { data: [category] }
    if (config.method === 'post') {
      writes(url.pathname, JSON.parse(config.data), config.headers.get('If-Match'), config.headers.get('Idempotency-Key'))
      return url.pathname.endsWith('/transitions') ? { data: ticket, etag: '"ticket-2"' }
        : { data: { ...ticket, ...JSON.parse(config.data), number: null, status: 'DRAFT', version: 1 }, etag: '"ticket-1"' }
    }
    return { data: url.pathname.endsWith('/actions') ? actions
      : url.pathname.endsWith('/ticket-1') ? ticket : [], etag: '"ticket-2"' }
  })
  const submit = await screen.findByRole('button', { name: '正式提交' })
  fireEvent.click(submit)
  expect(await screen.findByText('请输入工单标题。')).toBeTruthy()
  expect(writes).not.toHaveBeenCalled()
  fireEvent.change(screen.getByLabelText('标题'), { target: { value: ticket.title } })
  fireEvent.change(screen.getByLabelText('详细描述'), { target: { value: ticket.description } })
  await screen.findByRole('option', { name: category.name })
  fireEvent.change(screen.getByLabelText('分类'), { target: { value: category.id } })
  fireEvent.click(submit)
  expect(await screen.findByRole('heading', { name: ticket.title })).toBeTruthy()
  expect(writes.mock.calls.map(call => call.slice(0, 3))).toEqual([
    ['/tenants/first/tickets', { title: ticket.title, description: ticket.description, categoryId: category.id, priority: 'P3' }, undefined],
    ['/tenants/first/tickets/ticket-1/transitions', { action: 'SUBMIT' }, '"ticket-1"'],
  ])
  expect(writes.mock.calls.every(call => typeof call[3] === 'string' && call[3].length >= 16)).toBe(true)
})

it('renders comments as text and exposes only the actions returned by the API', async () => {
  open('/t/first/tickets/ticket-1', url => ({
    data: url.pathname.endsWith('/ticket-1') ? ticket : url.pathname.endsWith('/actions') ? actions
      : url.pathname.endsWith('/comments') ? [{ id: 'one', authorDisplayName: '处理员',
        visibility: 'PUBLIC', body: '<script>alert(1)</script>', createdAt: ticket.createdAt }]
      : [],
    etag: '"ticket-2"',
  }))
  expect(await screen.findByText('<script>alert(1)</script>')).toBeTruthy()
  expect(screen.getByText('处理员')).toBeTruthy()
  expect(screen.queryByRole('button', { name: '分派工单' })).toBeNull()
  expect(screen.queryByRole('option', { name: '内部备注' })).toBeNull()
})

it('keeps the selected assignment after a failed write, then refreshes the current version before retrying a conflict', async () => {
  const submit = vi.fn()
  let version = 2
  let assigned = false
  open('/t/first/tickets/ticket-1', (url, config) => {
    if (url.pathname.endsWith('/assignees')) return { data: [{ membershipId: 'agent', displayName: '张处理员' }] }
    if (url.pathname.endsWith('/ticket-1')) return {
      data: { ...ticket, version, status: assigned ? 'ASSIGNED' : 'SUBMITTED', assigneeMembershipId: assigned ? 'agent' : null },
      etag: '"ticket-' + version + '"',
    }
    if (url.pathname.endsWith('/actions')) return { data: { ...actions, version, assignable: !assigned,
      assigneeDisplayName: assigned ? '张处理员' : null } }
    if (config.method === 'post' && url.pathname.endsWith('/assignments')) {
      submit(config.headers.get('If-Match'), config.headers.get('Idempotency-Key'), JSON.parse(config.data))
      if (version === 2) { version = 3; return { data: null, status: 412, code: 'VERSION_MISMATCH' } }
      version = 4
      assigned = true
      return { data: { assignment: { assigneeMembershipId: 'agent' }, ticketVersion: version } }
    }
    return { data: [] }
  }, [...basePermissions, 'ticket.read.tenant', 'ticket.assign', 'ticket.assignee.read'])
  fireEvent.click(await screen.findByRole('button', { name: '分派工单' }))
  const modal = within(await screen.findByRole('dialog', { name: '分派工单' }))
  await modal.findByRole('option', { name: '张处理员' })
  fireEvent.change(modal.getByLabelText('处理人员'), { target: { value: 'agent' } })
  fireEvent.click(modal.getByRole('button', { name: '确认分派' }))
  expect(await modal.findByText('工单已由其他成员更新。请刷新工单后确认并重试。')).toBeTruthy()
  expect((modal.getByLabelText('处理人员') as HTMLSelectElement).value).toBe('agent')
  expect((modal.getByRole('button', { name: '确认分派' }) as HTMLButtonElement).disabled).toBe(true)
  fireEvent.click(modal.getByRole('button', { name: '刷新工单' }))
  await waitFor(() => expect(screen.queryByRole('dialog', { name: '分派工单' })).toBeNull())
  await waitFor(() => expect(screen.queryByText('正在核对工单操作…')).toBeNull())
  fireEvent.click(await screen.findByRole('button', { name: '分派工单' }))
  const reopened = within(await screen.findByRole('dialog', { name: '分派工单' }))
  await reopened.findByRole('option', { name: '张处理员' })
  fireEvent.change(reopened.getByLabelText('处理人员'), { target: { value: 'agent' } })
  fireEvent.click(reopened.getByRole('button', { name: '确认分派' }))
  expect(await screen.findByText('已分派')).toBeTruthy()
  expect(submit.mock.calls[0]?.[0]).toBe('"ticket-2"')
  expect(submit.mock.calls[1]?.[0]).toBe('"ticket-3"')
  expect(submit.mock.calls[1]?.[1]).not.toBe(submit.mock.calls[0]?.[1])
  expect(submit.mock.calls[1]?.[2]).toEqual({ assigneeMembershipId: 'agent' })
})

it('starts work and publishes authorized internal notes with the selected visibility', async () => {
  let current: typeof ticket = { ...ticket, status: 'ASSIGNED' }
  const comments: unknown[] = []
  const submit = vi.fn()
  open('/t/first/tickets/ticket-1', (url, config) => {
    if (url.pathname.endsWith('/ticket-1')) return { data: current, etag: '"ticket-' + current.version + '"' }
    if (url.pathname.endsWith('/actions')) return { data: { ...actions, version: current.version,
      allowedActions: current.status === 'ASSIGNED' ? ['START'] : ['RESOLVE'], canCommentInternal: true } }
    if (url.pathname.endsWith('/transitions') && config.method === 'post') {
      submit(JSON.parse(config.data), config.headers.get('If-Match'))
      current = { ...current, status: 'IN_PROGRESS', version: 3 }
      return { data: current, etag: '"ticket-3"' }
    }
    if (url.pathname.endsWith('/comments')) {
      if (config.method === 'post') {
        const saved = { ...JSON.parse(config.data), id: 'new', authorDisplayName: '处理员', createdAt: ticket.createdAt }
        submit(JSON.parse(config.data), config.headers.get('Idempotency-Key'))
        comments.push(saved)
        return { data: saved }
      }
      return { data: comments }
    }
    return { data: [] }
  }, [...basePermissions, 'ticket.read.assigned', 'ticket.comment.internal'])
  fireEvent.click(await screen.findByRole('button', { name: '开始处理' }))
  expect(await screen.findByRole('button', { name: '提交处理结果' })).toBeTruthy()
  expect(screen.getByText('处理中')).toBeTruthy()
  fireEvent.change(screen.getByLabelText('回复内容'), { target: { value: '只供组内查阅的记录。' } })
  fireEvent.change(screen.getByLabelText('可见范围'), { target: { value: 'INTERNAL' } })
  fireEvent.click(screen.getByRole('button', { name: '发布回复' }))
  expect(await screen.findByText('只供组内查阅的记录。')).toBeTruthy()
  expect(submit.mock.calls[0]).toEqual([{ action: 'START' }, '"ticket-2"'])
  expect(submit.mock.calls[1]?.[0]).toEqual({ body: '只供组内查阅的记录。', visibility: 'INTERNAL' })
  expect(submit.mock.calls[1]?.[1]).toMatch(/^[a-f0-9-]{36}$/)
})

it('keeps tenant records and dashboard counts separate after a switch', async () => {
  open('/t/first/tickets/mine', url => {
    if (url.pathname.endsWith('/categories')) return { data: [category] }
    if (url.pathname === '/tenants/second/tickets/summary') return { data: { mineOpen: 0, mineSubmitted: 0 } }
    if (url.pathname === '/tenants/second/tickets') return { data: [] }
    return { data: [ticket] }
  })
  expect(await screen.findByRole('link', { name: ticket.title })).toBeTruthy()
  await screen.findByRole('option', { name: second.name })
  fireEvent.change(screen.getByLabelText('切换组织'), { target: { value: second.id } })
  expect(await screen.findByRole('heading', { name: second.name })).toBeTruthy()
  expect(await screen.findByRole('link', { name: /已提交工单 0/ })).toBeTruthy()
  expect(screen.queryByRole('link', { name: ticket.title })).toBeNull()
})

it('recovers from a list API outage without rendering invented tickets', async () => {
  let failed = false
  open('/t/first/tickets/mine', url => {
    if (url.pathname.endsWith('/categories')) return { data: [category] }
    if (!failed) { failed = true; throw new AxiosError('Network error', AxiosError.ERR_NETWORK) }
    return { data: [ticket] }
  })
  expect(await screen.findByText('无法连接 API，请检查服务后重试。')).toBeTruthy()
  expect(screen.queryByRole('link', { name: ticket.title })).toBeNull()
  fireEvent.click(screen.getByRole('button', { name: '重试' }))
  expect(await screen.findByRole('link', { name: ticket.title })).toBeTruthy()
})

it('replays an unconfirmed draft creation before applying edits to the same draft', async () => {
  const sent = vi.fn()
  let draft = { ...ticket, number: null, status: 'DRAFT', version: 1, title: '初次填写的标题' }
  open('/t/first/tickets/new', (url, config) => {
    if (url.pathname.endsWith('/categories')) return { data: [category] }
    if (config.method === 'post') {
      sent(config.headers.get('Idempotency-Key'), JSON.parse(config.data))
      if (sent.mock.calls.length === 1) throw new AxiosError('Request timed out', AxiosError.ECONNABORTED)
      return { data: draft, etag: '"ticket-1"' }
    }
    if (config.method === 'patch') {
      expect(config.headers.get('If-Match')).toBe('"ticket-1"')
      draft = { ...draft, ...JSON.parse(config.data), version: 2 }
      return { data: draft, etag: '"ticket-2"' }
    }
    return { data: url.pathname.endsWith('/ticket-1') ? draft
      : url.pathname.endsWith('/actions') ? { ...actions, canEditDraft: true, version: 2 } : [], etag: '"ticket-2"' }
  })
  fireEvent.change(await screen.findByLabelText('标题'), { target: { value: draft.title } })
  fireEvent.change(screen.getByLabelText('详细描述'), { target: { value: draft.description } })
  await screen.findByRole('option', { name: category.name })
  fireEvent.change(screen.getByLabelText('分类'), { target: { value: category.id } })
  fireEvent.change(screen.getByLabelText('优先级'), { target: { value: draft.priority } })
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }))
  expect(await screen.findByText('无法连接 API，请检查服务后重试。')).toBeTruthy()
  fireEvent.change(screen.getByLabelText('标题'), { target: { value: '更正后的标题' } })
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }))
  expect(await screen.findByRole('heading', { name: '更正后的标题' })).toBeTruthy()
  expect(sent.mock.calls[1]).toEqual(sent.mock.calls[0])
})

it('consumes the save notice and clears it when the returned ticket version changes', async () => {
  const message = '工单已正式提交。'
  let current = ticket
  const client = open('/t/first/tickets/ticket-1', url => ({
    data: url.pathname.endsWith('/ticket-1') ? current
      : url.pathname.endsWith('/actions') ? { ...actions, version: current.version } : [],
    etag: '"ticket-' + current.version + '"',
  }), basePermissions, message)
  expect(await screen.findByText(message)).toBeTruthy()
  await waitFor(() => expect(screen.getByTestId('navigation-notice').textContent).toBe(''))
  current = { ...ticket, version: 3, status: 'CLOSED' }
  await act(() => client.invalidateQueries({ queryKey: ['workspace', 'tenant', 'first', 'tickets'] }))
  expect(await screen.findByText('已关闭')).toBeTruthy()
  expect(screen.queryByText(message)).toBeNull()
})

it('submits the waiting category and renders SLA values returned by the server', async () => {
  const waiting = vi.fn()
  let current = { ...ticket, status: 'IN_PROGRESS' }
  open('/t/first/tickets/ticket-1', (url, config) => {
    if (url.pathname.endsWith('/ticket-1')) return { data: current, etag: '"ticket-' + current.version + '"' }
    if (url.pathname.endsWith('/actions')) return { data: { ...actions, version: current.version,
      allowedActions: current.status === 'IN_PROGRESS' ? ['WAIT'] : ['RESUME'] } }
    if (url.pathname.endsWith('/transitions')) {
      waiting(JSON.parse(config.data), config.headers.get('If-Match'), config.headers.get('Idempotency-Key'))
      current = { ...current, status: 'PENDING', version: 3 }
      return { data: current, etag: '"ticket-3"' }
    }
    if (url.pathname.endsWith('/sla')) return { data: [{ cycleNo: 2, openedAt: ticket.createdAt, response: null,
      resolution: { budgetMinutes: 120, workSeconds: 3600, remainingSeconds: 3600,
        state: current.status === 'PENDING' ? 'PAUSED' : 'RUNNING', result: 'PENDING', dueAt: ticket.createdAt },
    }] }
    return { data: [] }
  }, [...basePermissions, 'sla.read', 'ticket.read.assigned', 'ticket.work'])
  expect(await screen.findByRole('heading', { name: '工单时效' })).toBeTruthy()
  expect(await screen.findByText('第 2 轮')).toBeTruthy()
  fireEvent.click(await screen.findByRole('button', { name: '等待反馈' }))
  const modal = within(await screen.findByRole('dialog', { name: '等待反馈' }))
  fireEvent.change(modal.getByLabelText('等待原因'), { target: { value: 'WAITING_REQUESTER' } })
  fireEvent.change(modal.getByLabelText('理由'), { target: { value: '需要请求人确认范围。' } })
  fireEvent.click(modal.getByRole('button', { name: '确认等待' }))
  expect(await screen.findByRole('button', { name: '继续处理' })).toBeTruthy()
  expect(await screen.findByText('已暂停')).toBeTruthy()
  expect(waiting.mock.calls[0]?.slice(0, 2)).toEqual([
    { action: 'WAIT', waitingReason: 'WAITING_REQUESTER', reason: '需要请求人确认范围。' }, '"ticket-2"',
  ])
  expect(waiting.mock.calls[0]?.[2]).toMatch(/^[a-f0-9-]{36}$/)
})

it('passes SLA risk criteria to the server and renders the returned breach', async () => {
  const requests: URL[] = []
  open('/t/first/tickets/mine', url => {
    if (url.pathname.endsWith('/categories')) return { data: [category] }
    requests.push(url)
    return { data: url.searchParams.get('slaRisk') === 'BREACHED' ? [{ ...ticket, slaRisk: 'BREACHED', slaRemainingSeconds: 0 }] : [] }
  }, [...basePermissions, 'sla.read'])
  fireEvent.change(await screen.findByLabelText('SLA 状态'), { target: { value: 'BREACHED' } })
  fireEvent.change(screen.getByLabelText('排序'), { target: { value: 'slaDueAsc' } })
  fireEvent.click(screen.getByRole('button', { name: '应用筛选' }))
  expect(await screen.findByRole('link', { name: ticket.title })).toBeTruthy()
  expect(within(screen.getByRole('table', { name: '工单列表' })).getByText('已超时')).toBeTruthy()
  expect(requests.at(-1)?.searchParams.get('slaRisk')).toBe('BREACHED')
  expect(requests.at(-1)?.searchParams.get('sort')).toBe('slaDueAsc')
})

it('prevents direct access to calendar management without querying privileged data', async () => {
  const request = vi.fn(() => ({ data: [] }))
  open('/t/first/admin/calendars', request)
  expect(await screen.findByRole('heading', { name: '无法访问此页面' })).toBeTruthy()
  expect(request).not.toHaveBeenCalled()
})

it('publishes a validated working calendar with two daily intervals and a holiday', async () => {
  const published = vi.fn()
  open('/t/first/admin/calendars', (url, config) => {
    if (config.method === 'post') {
      const body = JSON.parse(config.data)
      published(body, config.headers.get('Idempotency-Key'))
      return { data: { ...body, id: 'new-calendar', revision: 1 } }
    }
    return { data: [] }
  }, [...basePermissions, 'sla.manage'])
  fireEvent.click(await screen.findByRole('button', { name: '新建日历' }))
  fireEvent.change(screen.getByLabelText('日历标识'), { target: { value: 'shared' } })
  fireEvent.change(screen.getByLabelText('时区'), { target: { value: 'UTC' } })
  fireEvent.click(screen.getByRole('button', { name: '添加周一时段' }))
  fireEvent.change(screen.getByLabelText('周一结束时间 1'), { target: { value: '12:00' } })
  fireEvent.click(screen.getByRole('button', { name: '添加周一时段' }))
  fireEvent.change(screen.getByLabelText('周一开始时间 2'), { target: { value: '11:00' } })
  fireEvent.change(screen.getByLabelText('周一结束时间 2'), { target: { value: '17:00' } })
  fireEvent.click(screen.getByRole('button', { name: '发布日历版本' }))
  expect(await screen.findByText('周一的工作时段重叠。')).toBeTruthy()
  expect(published).not.toHaveBeenCalled()
  fireEvent.change(screen.getByLabelText('周一开始时间 2'), { target: { value: '13:00' } })
  fireEvent.click(screen.getByRole('button', { name: '添加例外日期' }))
  fireEvent.change(screen.getByLabelText('例外日期 1'), { target: { value: '2026-12-25' } })
  fireEvent.click(screen.getByRole('button', { name: '发布日历版本' }))
  const confirmation = within(await screen.findByRole('dialog', { name: '确认发布日历版本' }))
  fireEvent.click(confirmation.getByRole('button', { name: '确认发布' }))
  await waitFor(() => expect(published).toHaveBeenCalled())
  expect(published.mock.calls[0]?.[0]).toMatchObject({ key: 'shared', zoneId: 'UTC', baseRevision: 0,
    weeklyIntervals: { 1: [{ start: '09:00', end: '12:00' }, { start: '13:00', end: '17:00' }] },
    exceptions: [{ date: '2026-12-25', intervals: [] }],
  })
  expect(published.mock.calls[0]?.[1]).toMatch(/^[a-f0-9-]{36}$/)
})

const testCalendar = {
  id: 'calendar-1', key: 'default', revision: 1, zoneId: 'UTC', weeklyIntervals: {}, exceptions: [],
}
const testPolicy = {
  id: 'policy-1', name: '普通服务目标', priority: 'P3', revision: 1, calendarId: testCalendar.id,
  responseMinutes: 4, resolutionMinutes: 20, warningPct: 75, effectiveAt: ticket.createdAt, active: true,
}

it('requires reloading a conflicting configuration instead of republishing over a new revision', async () => {
  let policy = testPolicy
  const published = vi.fn()
  open('/t/first/admin/sla', (url, config) => {
    if (url.pathname.endsWith('/business-calendars')) return { data: [testCalendar] }
    if (url.pathname.endsWith('/sla-policies') && config.method === 'post') {
      published(JSON.parse(config.data))
      policy = { ...testPolicy, id: 'policy-2', revision: 2, name: '其他管理员的策略' }
      return { data: null, status: 409, code: 'REVISION_CONFLICT' }
    }
    return { data: url.searchParams.get('active') === 'true' ? [policy] : [] }
  }, [...basePermissions, 'sla.manage'])
  fireEvent.click(await screen.findByRole('button', { name: '编辑 P3 策略' }))
  const editor = within(await screen.findByRole('dialog', { name: '发布策略新版本' }))
  fireEvent.change(editor.getByLabelText('策略名称'), { target: { value: '拟发布的策略' } })
  fireEvent.click(editor.getByRole('button', { name: '发布策略版本' }))
  const confirmation = within(await screen.findByRole('dialog', { name: '确认发布策略版本' }))
  fireEvent.click(confirmation.getByRole('button', { name: '确认发布' }))
  expect(await confirmation.findByText('配置已有新版本。请加载最新版本，核对后重新发布。')).toBeTruthy()
  expect((confirmation.getByRole('button', { name: '确认发布' }) as HTMLButtonElement).disabled).toBe(true)
  fireEvent.click(confirmation.getByRole('button', { name: '加载最新版本' }))
  expect(await screen.findByText('其他管理员的策略')).toBeTruthy()
  expect(published).toHaveBeenCalledOnce()
  expect(published.mock.calls[0]?.[0]).toMatchObject({ priority: 'P3', name: '拟发布的策略', baseRevision: 1 })
})

it('opens a new solution cycle on reopen and retains the previous breach outcome', async () => {
  let current = { ...ticket, status: 'CLOSED' }
  const reopened = vi.fn()
  const previous = {
    cycleNo: 1, openedAt: ticket.createdAt, endedAt: ticket.createdAt, response: null,
    resolution: { budgetMinutes: 20, workSeconds: 1800, remainingSeconds: 0, state: 'COMPLETED',
      result: 'BREACHED', breachedAt: ticket.createdAt, completedAt: ticket.createdAt },
  }
  open('/t/first/tickets/ticket-1', (url, config) => {
    if (url.pathname.endsWith('/ticket-1')) return { data: current, etag: '"ticket-' + current.version + '"' }
    if (url.pathname.endsWith('/actions')) return { data: { ...actions, version: current.version,
      allowedActions: current.status === 'CLOSED' ? ['REOPEN'] : [] } }
    if (url.pathname.endsWith('/transitions')) {
      reopened(JSON.parse(config.data), config.headers.get('If-Match'))
      current = { ...current, status: 'REOPENED', version: 3 }
      return { data: current, etag: '"ticket-3"' }
    }
    if (url.pathname.endsWith('/sla')) return { data: current.status === 'CLOSED' ? [previous] : [
      { ...previous, cycleNo: 2, endedAt: null, resolution: {
        budgetMinutes: 20, remainingSeconds: 1200, workSeconds: 0, state: 'RUNNING', result: 'PENDING',
      } }, previous,
    ] }
    return { data: [] }
  }, [...basePermissions, 'sla.read', 'ticket.finish.self'])
  fireEvent.click(await screen.findByRole('button', { name: '重新打开' }))
  const dialog = within(await screen.findByRole('dialog', { name: '重新打开' }))
  fireEvent.change(dialog.getByLabelText('理由'), { target: { value: '症状再次出现。' } })
  fireEvent.click(dialog.getByRole('button', { name: '确认重开' }))
  const sla = within(await screen.findByRole('region', { name: '工单时效' }))
  expect(await sla.findByText('第 2 轮')).toBeTruthy()
  expect(sla.getByText('第 1 轮')).toBeTruthy()
  expect(sla.getByText('未达标')).toBeTruthy()
  expect(reopened.mock.calls[0]).toEqual([{ action: 'REOPEN', reason: '症状再次出现。' }, '"ticket-2"'])
})
