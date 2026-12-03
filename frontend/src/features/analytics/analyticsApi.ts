import { tenantKey, tenantPath, tenantRoute } from '../../shared/api/workspace'
import type { Priority, Status } from '../tickets/ticketApi'

type SlaAggregate = { met: number; eligible: number; rate: number | null; breached: number }
export type Summary = {
  from: string; to: string; reportZone: string; asOf: string;
  totalSubmitted: number; cancelled: number; queued: number; working: number; completed: number; backlog: number;
  resolvedCycles: number; medianResolutionWorkMinutes: number | null; resolutionSamples: number;
  averageResponseWorkMinutes: number | null; averageResolutionWorkMinutes: number | null;
  responseSla: SlaAggregate; resolutionSla: SlaAggregate;
  statusTotals: { status: Status; count: number }[];
  priorityTotals: { priority: Priority; count: number }[];
  categoryTotals: { categoryId: string | null; name: string; count: number }[];
}
export type Trend = { reportZone: string; asOf: string; buckets: { date: string; submitted: number; closed: number; resolved: number }[] }
export type Workload = { membershipId: string; displayName: string; activeAssigned: number; resolvedCycles: number }
export type ReportFilters = { from: string; to: string; categoryId?: string }

export const analyticsApi = (id: string) => tenantPath(id) + '/analytics'
export const analyticsRoute = (id: string) => tenantRoute(id) + '/analytics'
export const analyticsKey = (id: string) => [...tenantKey(id), 'analytics'] as const
export const datePattern = /^\d{4}-\d{2}-\d{2}$/

export function reportingWindow(zone: string, days: number, now = new Date()): ReportFilters {
  const time = new Intl.DateTimeFormat('en', { year: 'numeric', month: '2-digit', day: '2-digit',
    timeZone: validZone(zone) }).formatToParts(now)
  const localDay = new Date(Date.UTC(Number(time.find(item => item.type === 'year')?.value),
    Number(time.find(item => item.type === 'month')?.value) - 1, Number(time.find(item => item.type === 'day')?.value)))
  const exclusiveEnd = new Date(localDay)
  exclusiveEnd.setUTCDate(localDay.getUTCDate() + 1)
  localDay.setUTCDate(localDay.getUTCDate() - days + 1)
  return { from: localDay.toISOString().slice(0, 10), to: exclusiveEnd.toISOString().slice(0, 10) }
}

function validZone(zone: string) {
  try { new Intl.DateTimeFormat('en', { timeZone: zone }) } catch { return 'UTC' }
  return zone
}
