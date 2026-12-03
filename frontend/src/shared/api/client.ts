import axios from 'axios'

type ErrorKind = 'network' | 'http' | 'contract'

export class ApiError extends Error {
  constructor(
    readonly kind: ErrorKind,
    readonly code: string,
    readonly status?: number,
    readonly requestId?: string,
  ) {
    super(code)
    this.name = 'ApiError'
  }
}

export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

const baseURL = import.meta.env.VITE_API_BASE_URL || '/api/v1'
if (baseURL !== '/api/v1') {
  throw new Error('VITE_API_BASE_URL must be the same-origin /api/v1 path.')
}

export const api = axios.create({
  baseURL,
  allowAbsoluteUrls: false,
  timeout: 5_000,
  headers: { Accept: 'application/json, application/problem+json' },
})

api.interceptors.response.use(undefined, async (error: unknown) => {
  if (axios.isCancel(error) || !axios.isAxiosError(error)) {
    return Promise.reject(error)
  }
  if (!error.response) {
    return Promise.reject(new ApiError('network', 'NETWORK_UNAVAILABLE'))
  }

  const { status } = error.response
  let data: unknown = error.response.data
  if (data instanceof Blob && data.type.startsWith('application/problem+json') && data.size < 65_536) {
    try { data = JSON.parse(await data.text()) } catch { data = undefined }
  }
  if (isRecord(data) && typeof data.code === 'string' && typeof data.requestId === 'string') {
    return Promise.reject(new ApiError('http', data.code, status, data.requestId))
  }
  return Promise.reject(new ApiError('http', 'UNEXPECTED_HTTP_RESPONSE', status))
})
