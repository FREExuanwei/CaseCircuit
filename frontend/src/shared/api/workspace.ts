import { useInfiniteQuery } from '@tanstack/react-query'
import type { InfiniteData } from '@tanstack/react-query'
import type { AxiosProgressEvent } from 'axios'
import { api, ApiError, isRecord } from './client'
export { tenantRoute } from '../routes'

export type User = { id: string; email: string; displayName: string; status: string }
export type Session = { user: User; platformAdmin: boolean }
export type Organization = { id: string; slug: string; name: string; reportZone: string; status: string; ownerMembershipId?: string }
export type Access = { membershipId: string; roleCodes: string[]; permissionCodes: string[] }
export type Member = { id: string; userId: string; displayName: string; status: string; roleCodes: string[]; joinedAt: string }
export type Role = { code: string; name: string; permissionCodes: string[] }
export type Permission = { code: string; description: string }
export type Invitation = { id: string; email: string; status: string; expiresAt: string }
export type Audit = { id: string; action: string; targetType: string; requestId: string; occurredAt: string }

export const sessionKey = ['workspace', 'session'] as const
export const organizationsKey = ['workspace', 'organizations'] as const
export const tenantKey = (id: string) => ['workspace', 'tenant', id] as const
export const tenantPath = (id: string) => '/tenants/' + encodeURIComponent(id)
export const expiredEvent = 'casecircuit-session-expired'

type Envelope<T> = { data: T; meta: { requestId: string; nextCursor?: string | null; ticketEtag?: string; asOf?: string } }
type Page<T> = Envelope<T[]> & { etag?: string }

function envelope<T>(value: unknown): Envelope<T> {
  if (!isRecord(value) || !('data' in value) || !isRecord(value.meta) || typeof value.meta.requestId !== 'string') {
    throw new ApiError('contract', 'UNEXPECTED_API_RESPONSE')
  }
  return value as Envelope<T>
}

function checkSession(error: unknown): never {
  if (error instanceof ApiError && error.status === 401) window.dispatchEvent(new Event(expiredEvent))
  throw error
}

export async function read<T>(path: string, signal?: AbortSignal): Promise<T> {
  return (await readResponse<T>(path, signal)).data
}

export async function readResponse<T>(path: string, signal?: AbortSignal) {
  const response = await api.get(path, { signal }).catch(checkSession)
  return { ...envelope<T>(response.data), etag: response.headers.etag as string | undefined }
}

export async function readBlob(path: string, signal?: AbortSignal): Promise<Blob> {
  const response = await api.get<Blob>(path, {
    signal, responseType: 'blob', timeout: 60_000,
    headers: { Accept: 'image/png, image/jpeg, text/plain, application/octet-stream, application/problem+json' },
  }).catch(checkSession)
  return response.data
}

export async function loadSession(signal: AbortSignal): Promise<Session | null> {
  try {
    return envelope<Session>((await api.get('/auth/session', { signal })).data).data
  } catch (error) {
    if (error instanceof ApiError && error.status === 401) return null
    throw error
  }
}

export async function write<T>(method: 'post' | 'patch' | 'put' | 'delete', path: string, body?: unknown,
  key?: string): Promise<T> {
  return (await writeResponse<T>(method, path, body, { key })).data
}

export async function writeResponse<T>(method: 'post' | 'patch' | 'put' | 'delete', path: string, body?: unknown,
  { key, etag, signal, timeout, onUploadProgress }: {
    key?: string; etag?: string; signal?: AbortSignal; timeout?: number;
    onUploadProgress?: (event: AxiosProgressEvent) => void;
  } = {}) {
  const csrf = await read<{ headerName: string; token: string }>('/auth/csrf', signal)
  if (csrf.headerName !== 'X-CSRF-TOKEN' || typeof csrf.token !== 'string') {
    throw new ApiError('contract', 'UNEXPECTED_API_RESPONSE')
  }
  const result = await api.request({
    method, url: path, data: body, signal, timeout, onUploadProgress,
    headers: { [csrf.headerName]: csrf.token, ...(key ? { 'Idempotency-Key': key } : {}), ...(etag ? { 'If-Match': etag } : {}) },
  }).catch(error => {
    if (path === '/auth/login' || path === '/auth/register') throw error
    return checkSession(error)
  })
  return { ...(result.status === 204 ? { data: undefined as T, meta: undefined } : envelope<T>(result.data)),
    etag: result.headers.etag as string | undefined }
}

export function usePaged<T>(queryKey: readonly unknown[], path: string, enabled = true, limit = 20,
  filters: Record<string, string> = {}, refetchInterval?: number | ((items: T[]) => number | false)) {
  return useInfiniteQuery<Page<T>, Error, InfiniteData<Page<T>, string | null>, readonly unknown[], string | null>({
    queryKey,
    enabled,
    refetchInterval: typeof refetchInterval === 'function'
      ? query => refetchInterval(query.state.data?.pages.flatMap(page => page.data) ?? [])
      : refetchInterval,
    initialPageParam: null as string | null,
    queryFn: async ({ pageParam, signal }) => {
      const params = new URLSearchParams({ ...filters, limit: String(limit) })
      if (pageParam) params.set('cursor', pageParam)
      return readResponse<T[]>(path + '?' + params, signal)
    },
    getNextPageParam: page => page.meta.nextCursor ?? undefined,
  })
}
