import { AxiosError } from 'axios'
import { afterEach, describe, expect, it } from 'vitest'
import { api } from '../../shared/api/client'
import { getApplicationHealth } from './healthApi'

const originalAdapter = api.defaults.adapter
afterEach(() => { api.defaults.adapter = originalAdapter })

describe('health API contract', () => {
  it('uses the same-origin health URL and returns the backend envelope', async () => {
    api.defaults.adapter = async (config) => {
      expect(config.baseURL).toBe('/api/v1')
      expect(config.url).toBe('/health')
      expect(config.params).toEqual({ probe: 'readiness' })
      return {
        config, status: 200, statusText: 'OK', headers: {},
        data: {
          data: {
            status: 'UP', service: 'casecircuit-api', probe: 'readiness', checkedAt: '2026-11-29T03:00:00Z',
          },
          meta: { requestId: 'synthetic-health-api' },
        },
      }
    }

    await expect(getApplicationHealth()).resolves.toMatchObject({ meta: { requestId: 'synthetic-health-api' } })
  })

  it('rejects a malformed success response', async () => {
    api.defaults.adapter = async (config) => ({
      config, status: 200, statusText: 'OK', headers: {}, data: { data: { status: 'UP' } },
    })
    await expect(getApplicationHealth()).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })

  it('does not accept a liveness response as proof of readiness', async () => {
    api.defaults.adapter = async (config) => ({
      config, status: 200, statusText: 'OK', headers: {},
      data: {
        data: { status: 'UP', service: 'casecircuit-api', probe: 'liveness', checkedAt: '2026-11-29T03:00:00Z' },
        meta: { requestId: 'synthetic-liveness' },
      },
    })
    await expect(getApplicationHealth()).rejects.toMatchObject({ code: 'INVALID_RESPONSE' })
  })

  it('keeps the Problem Details code and request ID when the app is unavailable', async () => {
    api.defaults.adapter = async (config) => {
      throw new AxiosError('Service unavailable', AxiosError.ERR_BAD_RESPONSE, config, undefined, {
        config, status: 503, statusText: 'Service Unavailable', headers: {},
        data: {
          type: 'about:blank', title: 'Service Unavailable', status: 503,
          detail: 'Application is not ready.', instance: '/api/v1/health',
          code: 'DEPENDENCY_UNAVAILABLE', requestId: 'synthetic-health-error',
        },
      })
    }

    await expect(getApplicationHealth()).rejects.toMatchObject({
      kind: 'http', status: 503, code: 'DEPENDENCY_UNAVAILABLE', requestId: 'synthetic-health-error',
    })
  })
})
