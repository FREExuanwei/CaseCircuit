import { Button } from 'antd'
import type { ReactNode } from 'react'
import { Link } from 'react-router'
import { useOrganization } from '../tenant/workspaceContext'
import { duration, riskNames } from '../sla/slaApi'
import { ApiError } from '../../shared/api/client'
import { priorities, statuses, ticketRoute } from './ticketApi'
import type { Priority, Status, Ticket } from './ticketApi'
import { EmptyState, Loading, LoadMore, RequestError } from '../../shared/api/workspaceUi'
import './tickets.css'

export function NewTicketLink() {
  const { can, id } = useOrganization()
  return can('ticket.create') && <Link to={ticketRoute(id, 'new')} className="cc-action ticket-primary">新建工单</Link>
}

export function TicketStatus({ status }: { status: Status }) {
  return <span className="ticket-badge ticket-status" data-value={status}>{statuses[status] ?? status}</span>
}

export function TicketPriority({ priority }: { priority: Priority }) {
  return <span className="ticket-badge ticket-priority" data-value={priority}>{priority} {priorities[priority]}</span>
}

export function DateTime({ value, timeZone }: { value: string; timeZone?: string }) {
  const workspace = useOrganization()
  const time = new Date(value)
  if (Number.isNaN(time.getTime())) return <>—</>
  const options = {
    timeZoneName: 'short', year: 'numeric',
    month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  } as const
  let format: Intl.DateTimeFormat
  try { format = new Intl.DateTimeFormat('zh-CN', { ...options, timeZone: timeZone ?? workspace?.organization.reportZone ?? 'UTC' }) }
  catch { format = new Intl.DateTimeFormat('zh-CN', { ...options, timeZone: 'UTC' }) }
  return <time dateTime={value}>{format.format(time)}</time>
}

export function TicketTable({ items, recent = false, showSla = false }: { items: Ticket[]; recent?: boolean; showSla?: boolean }) {
  const { id } = useOrganization()
  return <div className="ticket-table-region">
    <table className="ticket-table" aria-label={recent ? '最近工单' : '工单列表'}>
      <thead>
        <tr><th scope="col">工单</th><th scope="col">状态</th><th scope="col">优先级</th>
          {!recent && <th scope="col">分类</th>}<th scope="col">处理人员</th>
          {showSla && <th scope="col">SLA 风险</th>}<th scope="col">更新时间</th></tr>
      </thead>
      <tbody>{items.map(item => <tr key={item.id}>
        <td><code className="ticket-number">{item.number ?? (item.status === 'DRAFT' ? '未编号草稿' : '未编号')}</code>
          <Link to={ticketRoute(id, item.id)} className="ticket-subject">{item.title || '未命名工单'}</Link></td>
        <td data-label="状态"><TicketStatus status={item.status} /></td>
        <td data-label="优先级"><TicketPriority priority={item.priority} /></td>
        {!recent && <td data-label="分类">{item.categoryName || '未分类'}</td>}
        <td data-label="处理人员">{item.assigneeDisplayName || '未分派'}</td>
        {showSla && <td data-label="SLA 风险"><TicketRisk ticket={item} /></td>}
        <td data-label="更新时间"><DateTime value={item.updatedAt} /></td>
      </tr>)}</tbody>
    </table>
  </div>
}

function TicketRisk({ ticket }: { ticket: Ticket }) {
  const { slaRisk, slaAsOf, slaDueAt } = ticket
  if (!slaRisk) return <>—</>
  const seconds = slaDueAt && slaAsOf ? (Date.parse(slaDueAt) - Date.parse(slaAsOf)) / 1000 : null
  return <>
    <span className="ticket-badge ticket-risk" data-value={slaRisk}>{riskNames[slaRisk]}</span>
    {slaDueAt && slaRisk !== 'BREACHED' && <small className="ticket-risk-time">
      {seconds !== null && Number.isFinite(seconds) ? '距截止 ' + duration(seconds) : <>截止 <DateTime value={slaDueAt} /></>}
    </small>}
  </>
}
type PagedState<T> = {
  data?: { pages: { data: T[] }[] }; error: unknown; isPending: boolean;
  hasNextPage: boolean; isFetchingNextPage: boolean;
  refetch: () => unknown; fetchNextPage: () => unknown;
}

export function PagedContent<T>({ query, empty, children }: {
  query: PagedState<T>; empty: string; children: (items: T[]) => ReactNode;
}) {
  if (query.isPending) return <Loading />
  if (query.error instanceof ApiError && (query.error.status === 403 || query.error.status === 404)) {
    return <RequestError error={query.error} retry={() => void query.refetch()} />
  }
  const items = query.data?.pages.flatMap(page => page.data) ?? []
  return <>
    <RequestError error={query.error} retry={() => void query.refetch()} />
    {items.length > 0 ? children(items) : !query.error && <EmptyState>{empty}</EmptyState>}
    <LoadMore {...query} />
  </>
}

export function TicketAccessDenied() {
  return <section className="cc-surface cc-panel"><h1>无法访问此页面</h1>
    <p className="cc-muted">当前组织角色没有此页面所需的权限。</p></section>
}

export function ReloadCommand({ refresh, label = '刷新工单' }: { refresh: () => void; label?: string }) {
  return <Button onClick={refresh}>{label}</Button>
}
