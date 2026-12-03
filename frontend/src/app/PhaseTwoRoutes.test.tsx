import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { AxiosError } from 'axios'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeAll, expect, it, vi } from 'vitest'
import { api } from '../shared/api/client'
import { prepareWorkspaceRoutes } from '../test/prepareWorkspaceRoutes'
import { App } from './App'

const originalAdapter = api.defaults.adapter
const user = { id: 'user-1', email: 'operator@example.test', displayName: '工作区成员', status: 'ACTIVE' }
const org = { id: 'org-1', slug: 'northstar', name: 'Northstar Lab', reportZone: 'Asia/Shanghai', status: 'ACTIVE' }
beforeAll(prepareWorkspaceRoutes)
afterEach(() => { api.defaults.adapter = originalAdapter })

function renderAt(path: string) {
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  render(<QueryClientProvider client={queryClient}>
    <MemoryRouter initialEntries={[path]}><App /></MemoryRouter>
  </QueryClientProvider>)
}

function stub(respond: (path: string, method: string) => unknown) {
  api.defaults.adapter = async config => {
    const result = respond(config.url ?? '', config.method ?? 'get')
    const response = { data: { data: result, meta: { requestId: 'test', nextCursor: null, limit: 20 } },
      status: 200, statusText: 'OK', headers: {}, config }
    if (typeof result === 'number') {
      throw new AxiosError('Request failed', 'ERR_BAD_REQUEST', config, undefined, {
        ...response, status: result, data: { code: result === 401 ? 'AUTH_REQUIRED' : 'FORBIDDEN', requestId: 'test' },
      })
    }
    return response
  }
}

async function fillLogin() {
  fireEvent.change(await screen.findByLabelText('邮箱'), { target: { value: user.email } })
  fireEvent.change(screen.getByLabelText('密码'), { target: { value: 'Synthetic password 2026' } })
  fireEvent.click(screen.getByRole('button', { name: '登录' }))
}

it('logs in and opens a real organization route while limiting navigation to granted permissions', async () => {
  let authenticated = false
  const access = vi.fn(() => ({ membershipId: 'member-1', roleCodes: ['REQUESTER'], permissionCodes: ['tenant.read'] }))
  stub((path, method) => {
    if (path === '/auth/registration') return { enabled: false }
    if (path === '/auth/session') return authenticated ? { user, platformAdmin: false } : 401
    if (path === '/auth/csrf') return { headerName: 'X-CSRF-TOKEN', token: 'synthetic-test-token' }
    if (path === '/auth/login' && method === 'post') { authenticated = true; return user }
    if (path.startsWith('/tenants?')) return [org]
    if (path === '/tenants/org-1/me') return access()
    if (path === '/tenants/org-1') return org
    return 404
  })
  renderAt('/login')
  await fillLogin()
  fireEvent.click(await screen.findByRole('link', { name: 'Northstar Lab' }))
  expect(await screen.findByRole('heading', { name: 'Northstar Lab', level: 1 })).toBeTruthy()
  expect(screen.queryByRole('link', { name: '成员管理' })).toBeNull()
  expect(access).toHaveBeenCalled()
  expect(screen.getByText('工作区成员')).toBeTruthy()
})

it('shows login feedback and keeps the form available on invalid credentials', async () => {
  stub(path => path === '/auth/registration' ? { enabled: false }
    : path === '/auth/csrf' ? { headerName: 'X-CSRF-TOKEN', token: 'synthetic-test-token' } : 401)
  renderAt('/login')
  await fillLogin()
  expect(await screen.findByText('邮箱或密码错误，或账户不可用。')).toBeTruthy()
  await waitFor(() => expect((screen.getByRole('button', { name: '登录' }) as HTMLButtonElement).disabled).toBe(false))
})

it('returns to the filtered organization list after authentication', async () => {
  let authenticated = false
  const listRequest = vi.fn()
  stub((path, method) => {
    if (path === '/auth/session') return authenticated ? { user, platformAdmin: false } : 401
    if (path === '/auth/registration') return { enabled: false }
    if (path === '/auth/csrf') return { headerName: 'X-CSRF-TOKEN', token: 'synthetic-test-token' }
    if (path === '/auth/login' && method === 'post') { authenticated = true; return user }
    if (path.startsWith('/tenants?')) return [org]
    if (path === '/tenants/org-1') return org
    if (path === '/tenants/org-1/me') return {
      membershipId: 'member-1', roleCodes: ['REQUESTER'], permissionCodes: ['tenant.read', 'ticket.read.self'],
    }
    if (path.startsWith('/tenants/org-1/tickets?')) { listRequest(path); return [] }
    return 404
  })
  renderAt('/t/org-1/tickets/mine?q=synthetic&status=SUBMITTED')
  await fillLogin()
  expect(await screen.findByRole('heading', { name: '我的工单' })).toBeTruthy()
  expect((screen.getByLabelText('关键词') as HTMLInputElement).value).toBe('synthetic')
  await waitFor(() => expect(listRequest).toHaveBeenCalledWith(expect.stringContaining('q=synthetic&status=SUBMITTED')))
})

it('returns an expired protected route to the login form', async () => {
  stub(path => path === '/auth/registration' ? { enabled: false } : 401)
  renderAt('/account')
  expect(await screen.findByRole('heading', { name: '登录 CaseCircuit' })).toBeTruthy()
})

it('revalidates access for a switched organization before showing its controls', async () => {
  const another = { ...org, id: 'org-2', slug: 'blue-harbor', name: 'Blue Harbor Studio' }
  const receiveAccess = vi.fn()
  stub(path => {
    if (path === '/auth/session') return { user, platformAdmin: false }
    if (path === '/tenants/org-1/me') return {
      membershipId: 'one', roleCodes: ['TENANT_ADMIN'], permissionCodes: ['tenant.read', 'members.read'],
    }
    if (path === '/tenants/org-2/me') {
      receiveAccess()
      return { membershipId: 'two', roleCodes: ['REQUESTER'], permissionCodes: ['tenant.read'] }
    }
    if (path === '/tenants/org-1') return org
    if (path === '/tenants/org-2') return another
    if (path.startsWith('/tenants?')) return [org, another]
    return 404
  })
  renderAt('/t/org-1')
  expect(await screen.findByRole('heading', { name: 'Northstar Lab' })).toBeTruthy()
  expect(screen.getByRole('link', { name: '成员管理' })).toBeTruthy()
  await screen.findByRole('option', { name: 'Blue Harbor Studio' })
  fireEvent.change(screen.getByLabelText('切换组织'), { target: { value: 'org-2' } })
  expect(await screen.findByRole('heading', { name: 'Blue Harbor Studio' })).toBeTruthy()
  expect(receiveAccess).toHaveBeenCalled()
  expect(screen.queryByRole('link', { name: '成员管理' })).toBeNull()
})
