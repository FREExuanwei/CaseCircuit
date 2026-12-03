import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { AxiosError } from 'axios'
import type { InternalAxiosRequestConfig } from 'axios'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeAll, expect, it, vi } from 'vitest'
import { api } from '../shared/api/client'
import { expiredEvent } from '../shared/api/workspace'
import { prepareWorkspaceRoutes } from '../test/prepareWorkspaceRoutes'
import { App } from './App'

const originalAdapter = api.defaults.adapter
beforeAll(prepareWorkspaceRoutes)
const at = '2026-12-02T10:00:00Z'
const first = { id: 'tenant-a', slug: 'north', name: '合成北区', reportZone: 'Asia/Shanghai', status: 'ACTIVE' }
const second = { ...first, id: 'tenant-b', slug: 'south', name: '合成南区' }
const user = { id: 'user-1', email: 'phase5@example.test', displayName: '合成用户', status: 'ACTIVE' }
const category = { id: 'category-1', code: 'SYNTHETIC', name: '合成支持', active: true }
const ticket = { id: 'ticket-1', title: '合成工单', number: 'CC-000012', description: '合成文件联调。',
  status: 'SUBMITTED', priority: 'P3', createdAt: at, updatedAt: at, version: 2 }
const note = { id: 'note-1', ticketId: ticket.id, type: 'TICKET_ASSIGNED', createdAt: at, readAt: null }
type Reply = { data: unknown; etag?: string; status?: number; code?: string }
type Handler = (url: URL, config: InternalAxiosRequestConfig) => Reply | Promise<Reply>

afterEach(() => {
  api.defaults.adapter = originalAdapter
  vi.unstubAllGlobals()
})

function route(path: string, permissions: string[], handler: Handler) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  api.defaults.adapter = async config => {
    const url = new URL(config.url ?? '', 'https://example.test')
    const pathname = url.pathname
    let result: Reply
    if (pathname === '/auth/session') result = { data: { user, platformAdmin: false } }
    else if (pathname === '/auth/csrf') result = { data: { headerName: 'X-CSRF-TOKEN', token: 'synthetic-test-token' } }
    else if (pathname === '/tenants') result = { data: [first, second] }
    else if (pathname === '/tenants/tenant-a') result = { data: first }
    else if (pathname === '/tenants/tenant-b') result = { data: second }
    else if (pathname.endsWith('/me')) result = {
      data: { membershipId: pathname.split('/')[2] + '-member', roleCodes: ['REQUESTER'], permissionCodes: ['tenant.read', ...permissions] },
    }
    else result = await handler(url, config)
    const response = { data: { data: result.data, meta: { requestId: 'synthetic-phase5' } },
      status: result.status ?? 200, statusText: 'OK', headers: { etag: result.etag }, config }
    if (result.code) throw new AxiosError('Test HTTP error', 'ERR_BAD_REQUEST', config, undefined, {
      ...response, data: { code: result.code, requestId: 'synthetic-phase5' },
    })
    return response
  }
  return render(<QueryClientProvider client={client}><MemoryRouter initialEntries={[path]}><App /></MemoryRouter></QueryClientProvider>)
}

class TestSource extends EventTarget {
  static created: TestSource[] = []
  onopen: (() => void) | null = null
  onerror: (() => void) | null = null
  closed = false
  constructor(readonly url: string, readonly options: EventSourceInit) {
    super()
    TestSource.created.push(this)
  }
  close() { this.closed = true }
}

it('coalesces event bursts into a persisted refresh and closes a stream on session expiry', async () => {
  TestSource.created = []
  vi.stubGlobal('EventSource', TestSource)
  let unread = 0
  const count = vi.fn(() => ({ data: { count: unread } }))
  route('/t/tenant-a/notifications', ['notification.self'], url => {
    if (url.pathname.endsWith('/unread-count')) return count()
    return { data: unread ? [note] : [] }
  })
  await screen.findByText('暂无符合条件的通知。')
  await waitFor(() => expect(TestSource.created).toHaveLength(1))
  const stream = TestSource.created[0]
  expect(stream?.url).toBe('/api/v1/tenants/tenant-a/notifications/stream')
  expect(stream?.options.withCredentials).toBe(true)
  unread = 1
  act(() => {
    stream?.dispatchEvent(new Event('ready'))
    stream?.dispatchEvent(new Event('notifications-changed'))
    stream?.dispatchEvent(new Event('notifications-changed'))
  })
  expect(await screen.findByRole('link', { name: '查看工单' })).toBeTruthy()
  expect(screen.getByLabelText('1 条未读通知')).toBeTruthy()
  expect(count).toHaveBeenCalledTimes(2)
  act(() => window.dispatchEvent(new Event(expiredEvent)))
  expect(stream?.closed).toBe(true)
  expect(await screen.findByRole('heading', { name: '登录 CaseCircuit' })).toBeTruthy()
})

it('reloads persisted notifications after reconnect and closes the previous tenant connection', async () => {
  TestSource.created = []
  vi.stubGlobal('EventSource', TestSource)
  const view = route('/t/tenant-a/notifications', ['notification.self'], url => ({
    data: url.pathname.endsWith('/unread-count') ? { count: 0 } : [],
  }))
  await waitFor(() => expect(TestSource.created).toHaveLength(1))
  const original = TestSource.created[0]
  act(() => original?.onerror?.())
  expect(original?.closed).toBe(true)
  await waitFor(() => expect(TestSource.created).toHaveLength(2), { timeout: 2_500 })
  const recovered = TestSource.created[1]
  expect(recovered?.url).toBe(original?.url)
  fireEvent.change(screen.getByLabelText('切换组织'), { target: { value: second.id } })
  await waitFor(() => expect(TestSource.created.at(-1)?.url).toContain('/tenant-b/'), { timeout: 2_500 })
  expect(recovered?.closed).toBe(true)
  view.unmount()
  expect(TestSource.created.at(-1)?.closed).toBe(true)
})

it('queries unread notifications by type and persists marking them all read', async () => {
  const writes: string[] = []
  const lists: URL[] = []
  let unread = true
  route('/t/tenant-a/notifications', ['notification.self'], (url, config) => {
    if (url.pathname.endsWith('/unread-count')) return { data: { count: unread ? 1 : 0 } }
    if (config.method === 'put' && url.pathname.endsWith('/read-all')) {
      writes.push(url.pathname)
      unread = false
      return { data: { updatedCount: 1 } }
    }
    lists.push(url)
    return { data: unread ? [note] : [] }
  })
  fireEvent.click(await screen.findByRole('link', { name: '未读' }))
  fireEvent.change(screen.getByLabelText('通知类型'), { target: { value: 'TICKET_ASSIGNED' } })
  await waitFor(() => expect(lists.some(url => url.searchParams.get('unread') === 'true'
    && url.searchParams.get('type') === 'TICKET_ASSIGNED')).toBe(true))
  fireEvent.click(screen.getByRole('button', { name: '全部标为已读' }))
  expect(await screen.findByText('已将 1 条通知标为已读。')).toBeTruthy()
  expect(await screen.findByText('暂无未读通知。')).toBeTruthy()
  expect(writes).toEqual(['/tenants/tenant-a/notifications/read-all'])
})

it('uploads the selected file as multipart, gates pending downloads, and shows a download rejection', async () => {
  let attachment: Record<string, unknown> | undefined
  let available = false
  const body = vi.fn()
  route('/t/tenant-a/tickets/ticket-1', ['ticket.attachment.read', 'ticket.attachment.write'], (url, config) => {
    if (url.pathname.endsWith('/ticket-1')) return { data: ticket, etag: '"ticket-2"' }
    if (url.pathname.endsWith('/actions')) return { data: { version: 2, allowedActions: [], canUploadPublic: true,
      canUploadInternal: false, assignable: false, canCommentPublic: false, canCommentInternal: false, canEditDraft: false, canTriage: false } }
    if (config.method === 'post' && url.pathname.endsWith('/attachments')) {
      body(config.data.get('file')?.name, config.data.get('visibility'))
      attachment = { id: 'attachment-1', displayName: 'synthetic.txt', contentType: 'text/plain',
        byteSize: 14, visibility: 'PUBLIC', status: 'QUARANTINED', createdAt: at, canRemove: false }
      return { data: attachment, status: 202 }
    }
    if (url.pathname.endsWith('/attachments')) return { data: attachment
      ? [{ ...attachment, status: available ? 'AVAILABLE' : 'QUARANTINED' }] : [] }
    if (url.pathname.endsWith('/content')) return { data: null, status: 409, code: 'ATTACHMENT_NOT_READY' }
    return { data: [] }
  })
  const fileInput = await screen.findByLabelText('选择文件')
  expect(screen.queryByRole('option', { name: '内部附件' })).toBeNull()
  fireEvent.change(fileInput, { target: { files: [new File(['synthetic'], 'unsafe.js')] } })
  expect(screen.getByText('请选择 PNG、JPEG 或 TXT 文件。')).toBeTruthy()
  expect(body).not.toHaveBeenCalled()
  fireEvent.change(fileInput, { target: { files: [new File(['synthetic text'], 'synthetic.txt', { type: 'text/plain' })] } })
  fireEvent.click(screen.getByRole('button', { name: '上传附件' }))
  expect(await screen.findByText('待扫描')).toBeTruthy()
  expect(screen.queryByRole('button', { name: '下载 synthetic.txt' })).toBeNull()
  expect(body).toHaveBeenCalledWith('synthetic.txt', 'PUBLIC')
  available = true
  fireEvent.click(screen.getByRole('button', { name: '刷新附件' }))
  fireEvent.click(await screen.findByRole('button', { name: '下载 synthetic.txt' }))
  expect(await screen.findByText('附件尚未通过扫描，当前无法下载。')).toBeTruthy()
})

it('reports the closed attachment capability and hides upload controls even for an authorized member', async () => {
  route('/t/tenant-a/tickets/ticket-1', ['ticket.attachment.read', 'ticket.attachment.write'], url => {
    if (url.pathname.endsWith('/ticket-1')) return { data: ticket, etag: '"ticket-2"' }
    if (url.pathname.endsWith('/actions')) return { data: { version: 2, allowedActions: [], canUploadPublic: true,
      canUploadInternal: false, assignable: false, canCommentPublic: false, canCommentInternal: false, canEditDraft: false, canTriage: false } }
    if (url.pathname.endsWith('/attachments')) return { data: null, status: 503, code: 'ATTACHMENTS_DISABLED' }
    return { data: [] }
  })
  expect(await screen.findByText('当前环境未启用附件上传和下载。')).toBeTruthy()
  expect(screen.queryByLabelText('选择文件')).toBeNull()
  expect(screen.queryByRole('button', { name: '刷新附件' })).toBeNull()
})

const report = {
  from: '2026-12-01', to: '2026-12-03', reportZone: 'Asia/Shanghai', asOf: at,
  totalSubmitted: 3, cancelled: 0, queued: 1, working: 1, completed: 1, backlog: 2,
  resolvedCycles: 2, medianResolutionWorkMinutes: 8, resolutionSamples: 2,
  averageResponseWorkMinutes: null, averageResolutionWorkMinutes: 8,
  responseSla: { met: 0, eligible: 0, rate: null, breached: 0 },
  resolutionSla: { met: 1, eligible: 2, rate: 0.5, breached: 1 },
  statusTotals: [], priorityTotals: [], categoryTotals: [],
}

it('applies the same dated category range to every report and preserves empty SLA rates', async () => {
  const requests: URL[] = []
  route('/t/tenant-a/analytics', ['analytics.read', 'category.read'], url => {
    if (url.pathname.endsWith('/categories')) return { data: [category] }
    requests.push(url)
    if (url.pathname.endsWith('/summary')) return { data: report }
    if (url.pathname.endsWith('/trends')) return { data: { ...report, buckets: [] } }
    return { data: [] }
  })
  const form = within(await screen.findByRole('form', { name: '运营分析筛选' }))
  await form.findByRole('option', { name: category.name })
  fireEvent.change(form.getByLabelText('开始日期'), { target: { value: '2026-12-01' } })
  fireEvent.change(form.getByLabelText('截止日期'), { target: { value: '2026-12-03' } })
  fireEvent.change(form.getByLabelText('工单分类'), { target: { value: category.id } })
  fireEvent.click(form.getByRole('button', { name: '应用筛选' }))
  await waitFor(() => expect(requests.filter(url => url.searchParams.get('from') === '2026-12-01'
    && url.searchParams.get('to') === '2026-12-03' && url.searchParams.get('categoryId') === category.id)).toHaveLength(3))
  const kpis = within(await screen.findByRole('region', { name: '核心运营指标' }))
  expect(within(kpis.getByRole('article', { name: '已提交工单' })).getByText('3')).toBeTruthy()
  const sla = within(screen.getByRole('region', { name: 'SLA 达成情况' }))
  expect(sla.getByText('50%')).toBeTruthy()
  expect(sla.getByText('达标 0 / 有效样本 0 · 超时 0')).toBeTruthy()
  expect(screen.getByText('所选范围内没有工单趋势数据。')).toBeTruthy()
})

it('does not issue an analytics API request when the organization role cannot read statistics', async () => {
  const unexpected = vi.fn(() => ({ data: [] }))
  route('/t/tenant-a/analytics', [], unexpected)
  expect(await screen.findByRole('heading', { name: '无法访问此页面' })).toBeTruthy()
  expect(unexpected).not.toHaveBeenCalled()
  expect(screen.queryByRole('link', { name: '运营分析' })).toBeNull()
})
