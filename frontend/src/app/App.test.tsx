import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { AxiosError } from 'axios'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api } from '../shared/api/client'
import { App } from './App'

const originalAdapter = api.defaults.adapter
const healthy = {
  data: {
    service: 'casecircuit-api', status: 'UP', probe: 'readiness', checkedAt: '2026-11-29T03:00:00Z',
  },
  meta: { requestId: 'synthetic-healthy-request' },
}

afterEach(() => { api.defaults.adapter = originalAdapter })
beforeEach(() => { localStorage.clear() })

function renderRoute(path: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter initialEntries={[path]}><App /></MemoryRouter>
    </QueryClientProvider>,
  )
}

describe('application routes and connection', () => {
  it('starts in dark mode and keeps the chosen light theme after remounting', () => {
    const page = renderRoute('/unknown')
    expect(document.documentElement.dataset.theme).toBe('dark')
    fireEvent.click(screen.getByRole('button', { name: '切换浅色主题' }))
    expect(document.documentElement.dataset.theme).toBe('light')

    page.unmount()
    renderRoute('/unknown')
    expect(document.documentElement.dataset.theme).toBe('light')
    expect(screen.getByRole('button', { name: '切换深色主题' })).toBeTruthy()
  })

  it('shows the backend request ID and navigates from workspace to diagnostics', async () => {
    api.defaults.adapter = async (config) => ({
      data: healthy, status: 200, statusText: 'OK', headers: {}, config,
    })

    renderRoute('/')
    expect(screen.getByRole('heading', { name: '工作台', level: 1 })).toBeTruthy()
    fireEvent.click(screen.getByRole('link', { name: '连接诊断' }))
    expect(await screen.findByRole('heading', { name: '连接诊断', level: 1 })).toBeTruthy()
    expect(await screen.findByText('synthetic-healthy-request')).toBeTruthy()
  })

  it('shows an outage and replaces it after a successful retry', async () => {
    const adapter = vi.fn()
      .mockRejectedValueOnce(new AxiosError('Network error', AxiosError.ERR_NETWORK))
      .mockImplementationOnce(async (config) => ({
        data: healthy, status: 200, statusText: 'OK', headers: {}, config,
      }))
    api.defaults.adapter = adapter

    renderRoute('/health')
    expect(await screen.findByText('无法连接 API')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: '重新检查' }))
    expect(await screen.findByText('synthetic-healthy-request')).toBeTruthy()
    await waitFor(() => expect(screen.queryByText('无法连接 API')).toBeNull())
    expect(adapter).toHaveBeenCalledTimes(2)
  })

  it('provides navigation back from an unknown route', () => {
    renderRoute('/unknown')
    expect(screen.getByRole('heading', { name: '页面不存在', level: 1 })).toBeTruthy()
    expect(screen.getByRole('link', { name: '返回工作台' }).getAttribute('href')).toBe('/')
  })
})
