import { api, ApiError, isRecord } from '../../shared/api/client'

export interface HealthResponse {
  data: {
    service: string
    status: 'UP'
    probe: 'readiness'
    checkedAt: string
  }
  meta: { requestId: string }
}

function isHealthResponse(value: unknown): value is HealthResponse {
  if (!isRecord(value) || !isRecord(value.data) || !isRecord(value.meta)) return false
  const { data, meta } = value

  return data.status === 'UP'
    && data.probe === 'readiness'
    && typeof data.service === 'string' && data.service.length > 0
    && typeof data.checkedAt === 'string' && Number.isFinite(Date.parse(data.checkedAt))
    && typeof meta.requestId === 'string' && meta.requestId.length > 0
}

export async function getApplicationHealth(signal?: AbortSignal): Promise<HealthResponse> {
  const response = await api.get<unknown>('/health', { params: { probe: 'readiness' }, signal })
  if (!isHealthResponse(response.data)) {
    throw new ApiError('contract', 'INVALID_RESPONSE', response.status)
  }
  return response.data
}
