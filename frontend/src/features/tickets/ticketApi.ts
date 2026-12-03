import { useMutation } from '@tanstack/react-query'
import { useRef } from 'react'
import { ApiError } from '../../shared/api/client'
import { readResponse, tenantKey, tenantPath, tenantRoute, writeResponse } from '../../shared/api/workspace'
import type { SlaRisk, WaitingReason } from '../sla/slaApi'

export const statuses = {
  DRAFT: '草稿', SUBMITTED: '待分派', ASSIGNED: '已分派', IN_PROGRESS: '处理中', PENDING: '等待反馈',
  RESOLVED: '待确认', CLOSED: '已关闭', REOPENED: '已重开', CANCELLED: '已取消',
} as const
export type Status = keyof typeof statuses

export const priorities = { P1: '紧急', P2: '高', P3: '常规', P4: '低' } as const
export type Priority = keyof typeof priorities

export const scopes = {
  mine: { label: '我的工单', permission: 'ticket.read.self', description: '查看你创建的草稿、已提交工单及处理进度。' },
  assigned: { label: '待处理工单', permission: 'ticket.read.assigned', description: '查看当前分派给你的工单和处理进度。' },
  queue: { label: '工单管理', permission: 'ticket.read.tenant', description: '查看组织已提交的工单，按条件筛选后分派或转交。' },
} as const
export type Scope = keyof typeof scopes

export const actionNames = {
  SUBMIT: '正式提交', ASSIGN: '分派工单', TRANSFER: '转交工单', START: '开始处理', WAIT: '等待反馈',
  RESUME: '继续处理', RESOLVE: '提交处理结果', CLOSE: '确认解决并关闭', REOPEN: '重新打开', CANCEL: '取消工单',
  TRIAGE: '调整分类与优先级',
} as const
export type Action = keyof typeof actionNames

export type Category = { id: string; code: string; name: string; active: boolean }
export type Assignee = { membershipId: string; displayName: string }
export type Ticket = {
  id: string; number: string | null; title: string; description: string; categoryId: string | null;
  categoryName?: string | null; priority: Priority; status: Status; requesterMembershipId: string;
  requesterDisplayName?: string | null; assigneeMembershipId?: string | null; assigneeDisplayName?: string | null;
  createdAt: string; updatedAt: string; version: number;
  waitingReason?: WaitingReason | null;
  slaRisk?: SlaRisk | null; slaDueAt?: string | null; slaAsOf?: string | null;
}
export type Draft = Pick<Ticket, 'title' | 'description' | 'categoryId' | 'priority'>

export type Actions = {
  allowedActions: Action[]; assignable: boolean; version: number;
  canEditDraft: boolean; canTriage: boolean; canCommentPublic: boolean; canCommentInternal: boolean;
  canUploadPublic?: boolean; canUploadInternal?: boolean;
  requesterDisplayName?: string | null; assigneeDisplayName?: string | null; categoryName?: string | null;
}
export type TicketSummary = { mineOpen: number | null; mineSubmitted: number | null;
  assignedOpen: number | null; queueOpen: number | null;
  mineAtRisk?: number | null; mineBreached?: number | null; assignedAtRisk?: number | null;
  assignedBreached?: number | null; queueAtRisk?: number | null; queueBreached?: number | null }
export type Comment = { id: string; visibility: 'PUBLIC' | 'INTERNAL'; authorDisplayName: string; body: string; createdAt: string }
export type Assignment = {
  id: string; assigneeDisplayName: string; actorDisplayName: string; startedAt: string;
  endedAt?: string | null; reason?: string | null;
}
export type HistoryEntry = { id: string; kind: 'STATUS' | 'TRIAGE'; action: Action; actorDisplayName?: string;
  fromStatus?: Status; toStatus?: Status; reason?: string | null; occurredAt: string; cycleNo?: number | null;
  oldPriority?: Priority; newPriority?: Priority; oldCategoryId?: string; newCategoryId?: string }
export type VersionedTicket = { data: Ticket; etag: string }

export const ticketRoot = (id: string) => [...tenantKey(id), 'tickets'] as const
export const categoryRoot = (id: string) => [...tenantKey(id), 'categories'] as const
export const ticketUrl = (tenantId: string, ticketId?: string) => tenantPath(tenantId) + '/tickets'
  + (ticketId ? '/' + encodeURIComponent(ticketId) : '')
export const ticketRoute = (tenantId: string, tail: string) => tenantRoute(tenantId) + '/tickets/' + encodeURIComponent(tail)

function versioned(result: { data: Ticket; etag?: string }): VersionedTicket {
  if (!result.etag || !/^"ticket-\d+"$/.test(result.etag)) throw new ApiError('contract', 'UNEXPECTED_API_RESPONSE')
  return { data: result.data, etag: result.etag }
}

export async function readTicket(tenantId: string, ticketId: string, signal: AbortSignal) {
  return versioned(await readResponse<Ticket>(ticketUrl(tenantId, ticketId), signal))
}

export async function createDraft(tenantId: string, input: Draft, key: string) {
  return versioned(await writeResponse<Ticket>('post', ticketUrl(tenantId), input, { key }))
}

export async function updateDraft(tenantId: string, ticketId: string, input: Partial<Draft>, etag: string) {
  return versioned(await writeResponse<Ticket>('patch', ticketUrl(tenantId, ticketId) + '/draft', input, { etag }))
}

export function isVersionConflict(error: unknown) {
  return error instanceof ApiError && (error.status === 412 || error.status === 428 || error.code === 'TICKET_STATE_CONFLICT')
}

export function hasUnconfirmedOutcome(error: unknown) {
  return error instanceof ApiError && (error.kind !== 'http' || (error.status ?? 0) >= 500)
}

/** Reuse a command key when a request may have reached the server and the user retries the same input. */
export function useCommandKeys() {
  const keys = useRef(new Map<string, string>())
  return (input: unknown) => {
    const signature = JSON.stringify(input)
    const known = keys.current.get(signature)
    if (known) return known
    const created = crypto.randomUUID()
    keys.current.set(signature, created)
    return created
  }
}

/** Close the interval before the first pending-state render so repeated clicks remain a single write. */
export function useTicketMutation<T, V>(mutationFn: (input: V) => Promise<T>) {
  const pending = useRef(false)
  const mutation = useMutation<T, unknown, V>({
    mutationFn,
    gcTime: 0,
    onSettled: () => { pending.current = false },
  })
  function run(input: V, onSuccess: (data: T) => void) {
    if (pending.current) return
    pending.current = true
    mutation.mutate(input, { onSuccess })
  }
  return { ...mutation, run }
}
