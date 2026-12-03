import { tenantKey, tenantPath } from '../../shared/api/workspace'
import type { Priority } from '../tickets/ticketApi'

export type Interval = { start: string; end: string }
export type CalendarException = { date: string; intervals: Interval[]; label?: string }
export type CalendarDraft = {
  key: string; baseRevision: number; zoneId: string;
  weeklyIntervals: Record<string, Interval[]>; exceptions: CalendarException[];
}
export type BusinessCalendar = Omit<CalendarDraft, 'baseRevision'> & {
  id: string; revision: number; tzdbVersion?: string; rulesFrom?: string; rulesUntil?: string;
}
export type Policy = {
  id: string; name: string; priority: Priority; revision: number; calendarId: string;
  responseMinutes: number; resolutionMinutes: number; warningPct: number;
  effectiveAt: string; retiredAt?: string | null; active: boolean;
}
export type PolicyDraft = Pick<Policy, 'name' | 'priority' | 'calendarId' | 'responseMinutes' | 'resolutionMinutes' | 'warningPct'>
  & { baseRevision: number }
export type RetirePolicy = { priority: Priority; baseRevision: number; active: false }

export const slaRoot = (id: string) => [...tenantKey(id), 'sla'] as const
export const calendarApi = (id: string) => tenantPath(id) + '/business-calendars'
export const policyApi = (id: string) => tenantPath(id) + '/sla-policies'
export const calendarKey = (id: string) => [...slaRoot(id), 'calendars'] as const
export const policiesKey = (id: string) => [...slaRoot(id), 'policies'] as const

export const waitingReasons = {
  WAITING_REQUESTER: '等待请求者反馈', WAITING_EXTERNAL: '等待外部协作',
} as const
export type WaitingReason = keyof typeof waitingReasons

export const riskNames = {
  AT_RISK: '临近超时', BREACHED: '已超时', ON_TRACK: '正常计时', PAUSED: '已暂停', NOT_APPLICABLE: '不适用',
} as const
export type SlaRisk = keyof typeof riskNames

export const metricStates = {
  RUNNING: '正常计时', PAUSED: '已暂停', AT_RISK: '临近超时', OVERDUE: '已超时',
  COMPLETED: '已完成', CANCELLED: '已停止',
} as const
export const metricResults = { PENDING: '待结算', MET: '已达标', BREACHED: '未达标', NOT_APPLICABLE: '不适用' } as const
export type SlaMetric = {
  budgetMinutes: number; workSeconds: number; remainingSeconds: number;
  dueAt?: string | null; completedAt?: string | null; pausedAt?: string | null;
  breachedAt?: string | null; warningAt?: string | null;
  state: keyof typeof metricStates; result: keyof typeof metricResults;
}
export type SlaCycle = {
  cycleNo: number; openedAt: string; endedAt?: string | null; endKind?: string | null;
  policyId?: string | null; lastResumedAt?: string | null; response?: SlaMetric | null; resolution: SlaMetric;
}

export function duration(seconds: number) {
  const minutes = Math.floor(Math.max(0, seconds) / 60)
  if (minutes === 0) return seconds > 0 ? '不足 1 分钟' : '0 分钟'
  const hours = Math.floor(minutes / 60)
  const tail = minutes % 60
  if (!hours) return minutes + ' 分钟'
  return hours + ' 小时' + (tail ? ' ' + tail + ' 分钟' : '')
}
