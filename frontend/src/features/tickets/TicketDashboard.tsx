import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { read, usePaged } from '../../shared/api/workspace'
import { Loading, PageHeading, RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { AnalyticsPreview } from '../analytics/AnalyticsPreview'
import { RecentNotifications } from '../notifications/NotificationUi'
import { NewTicketLink, TicketTable } from './TicketUi'
import { riskNames } from '../sla/slaApi'
import { scopes, ticketRoot, ticketRoute, ticketUrl } from './ticketApi'
import type { Scope, Ticket, TicketSummary } from './ticketApi'

const metrics = [
  { key: 'mineOpen', scope: 'mine', name: '我的待处理事项', note: '尚未结束的请求与草稿', tone: 'blue' },
  { key: 'mineSubmitted', scope: 'mine', name: '已提交工单', note: '由我正式提交的请求', tone: 'blue' },
  { key: 'assignedOpen', scope: 'assigned', name: '分派给我的工单', note: '待开始或正在处理', tone: 'cyan' },
  { key: 'queueOpen', scope: 'queue', name: '组织待分派工单', note: '等待首次分派或重开后再分派', tone: 'cyan' },
] as const

const riskMetrics = {
  mine: ['mineAtRisk', 'mineBreached'], assigned: ['assignedAtRisk', 'assignedBreached'], queue: ['queueAtRisk', 'queueBreached'],
} as const

export function TicketDashboard() {
  const { id, organization, can, access } = useOrganization()
  const scope: Scope | undefined = (['mine', 'assigned', 'queue'] as const).find(name => can(scopes[name].permission))
  const visible = metrics.filter(item => can(scopes[item.scope].permission))
  const riskScope: Scope | undefined = can('sla.read')
    ? (['assigned', 'queue', 'mine'] as const).find(name => can(scopes[name].permission)) : undefined
  const summary = useQuery({
    queryKey: [...ticketRoot(id), 'summary', access.permissionCodes],
    queryFn: ({ signal }) => read<TicketSummary>(ticketUrl(id) + '/summary', signal),
    enabled: visible.length > 0,
    refetchInterval: riskScope ? 30_000 : undefined,
  })
  const recent = usePaged<Ticket>([...ticketRoot(id), 'recent', scope, access.permissionCodes],
    ticketUrl(id), Boolean(scope), 6, scope ? { scope, sort: 'updatedDesc' } : {}, riskScope ? 30_000 : undefined)
  const recentItems = recent.data?.pages[0]?.data ?? []
  return <div className="ticket-page">
    <section className="cc-surface cc-panel ticket-dashboard-header">
      <PageHeading title={organization.name}><NewTicketLink /></PageHeading>
      <p className="cc-muted">服务工单工作台</p>
    </section>
    {visible.length > 0 && <section className="ticket-metrics" aria-label="工单概览">
      {visible.map(item => <Link key={item.key} to={ticketRoute(id, item.scope)} className="cc-surface ticket-metric" data-tone={item.tone}
        aria-label={item.name + ' ' + (summary.data?.[item.key] ?? (summary.isPending ? '正在加载' : '暂无数据'))}>
        <span>{item.name}</span>
        <strong aria-label={summary.isPending ? '正在加载' : undefined}>{summary.data?.[item.key] ?? '—'}</strong>
        <small>{item.note}</small>
      </Link>)}
    </section>}
    <RequestError error={summary.error} retry={() => void summary.refetch()} />
    {riskScope && <section className="cc-surface cc-panel ticket-risk-overview" aria-labelledby="sla-risk-overview">
      <div className="cc-panel-title">
        <div><h2 id="sla-risk-overview">SLA 风险概览</h2><p className="cc-muted">{scopes[riskScope].label}</p></div>
        <Link to={ticketRoute(id, riskScope) + '?sort=slaDueAsc'}>查看优先处理事项</Link>
      </div>
      <div className="ticket-risk-counts">
        {(['AT_RISK', 'BREACHED'] as const).map((risk, index) => {
          const field = riskMetrics[riskScope][index]
          const count = field ? summary.data?.[field] : null
          return <Link key={risk} to={ticketRoute(id, riskScope) + '?slaRisk=' + risk + '&sort=slaDueAsc'} data-risk={risk}
            aria-label={riskNames[risk] + ' ' + (count ?? '暂无数据')}>
            <span>{riskNames[risk]}</span><strong>{count ?? '—'}</strong>
          </Link>
        })}
      </div>
    </section>}
    {scope && <section className="cc-surface cc-panel ticket-table-panel" aria-labelledby="recent-ticket-heading">
      <div className="cc-panel-title">
        <h2 id="recent-ticket-heading">最近工单</h2>
        <Link to={ticketRoute(id, scope)}>查看{scopes[scope].label}</Link>
      </div>
      <RequestError error={recent.error} retry={() => void recent.refetch()} />
      {recent.isPending ? <Loading>正在加载工单…</Loading> : !recent.isError && (recentItems.length > 0
        ? <TicketTable recent items={recentItems} showSla={Boolean(riskScope)} /> : <div className="ticket-empty">
          <p>尚无最近更新的工单。</p>
        </div>)}
    </section>}
    {(can('notification.self') || can('analytics.read')) && <div className="ticket-workbench-extras">
      {can('notification.self') && <RecentNotifications scope={{ id, membershipId: access.membershipId }} />}
      {can('analytics.read') && <AnalyticsPreview />}
    </div>}
  </div>
}
