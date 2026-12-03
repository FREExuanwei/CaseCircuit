import { Alert, Button, Input } from 'antd'
import { useQuery } from '@tanstack/react-query'
import { lazy, Suspense, useState } from 'react'
import type { FormEvent } from 'react'
import { useSearchParams } from 'react-router'
import { read, tenantPath, usePaged } from '../../shared/api/workspace'
import { EmptyState, Loading, PageHeading, RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { DateTime, PagedContent, TicketAccessDenied } from '../tickets/TicketUi'
import { categoryRoot, priorities, statuses } from '../tickets/ticketApi'
import type { Category } from '../tickets/ticketApi'
import { analyticsApi, analyticsKey, datePattern, reportingWindow } from './analyticsApi'
import type { ReportFilters, Summary, Trend, Workload } from './analyticsApi'
import './analytics.css'

const TrendChart = lazy(() => import('./ReportCharts').then(module => ({ default: module.TrendChart })))
const DistributionChart = lazy(() => import('./ReportCharts').then(module => ({ default: module.DistributionChart })))
const millisecondsPerDay = 86_400_000

export function AnalyticsPage() {
  const { can } = useOrganization()
  return can('analytics.read') ? <AnalyticsWorkspace /> : <TicketAccessDenied />
}

function validRange(from: string, to: string) {
  if (!datePattern.test(from) || !datePattern.test(to)) return false
  const days = (Date.parse(to) - Date.parse(from)) / millisecondsPerDay
  return days > 0 && days <= 90
}

function AnalyticsWorkspace() {
  const { id, organization, access } = useOrganization()
  const [search, setSearch] = useSearchParams()
  const defaults = reportingWindow(organization.reportZone, 30)
  const from = search.get('from') ?? ''
  const to = search.get('to') ?? ''
  const categoryId = search.get('categoryId')
  const filters: ReportFilters = { ...(validRange(from, to) ? { from, to } : defaults),
    ...(categoryId ? { categoryId } : {}) }
  const path = analyticsApi(id)
  const key = [...analyticsKey(id), access.membershipId, access.permissionCodes, filters] as const
  const params = new URLSearchParams(filters).toString()
  const summary = useQuery({
    queryKey: [...key, 'summary'], queryFn: ({ signal }) => read<Summary>(path + '/summary?' + params, signal),
  })
  const trends = useQuery({
    queryKey: [...key, 'trends'], queryFn: ({ signal }) => read<Trend>(path + '/trends?' + params, signal),
  })
  const workload = usePaged<Workload>([...key, 'workload'], path + '/workload', true, 20, filters)
  return <div className="ticket-page analytics-page">
    <header className="ticket-page-header">
      <PageHeading title="运营分析" />
      <p className="cc-muted">查看 {organization.name} 的工单量、处理负荷与服务时效。</p>
    </header>
    <AnalyticsFilters key={params} filters={filters} onApply={next => setSearch(new URLSearchParams(next))}
      onReset={() => setSearch(new URLSearchParams())} />
    {summary.isPending && <Loading>正在统计工单指标…</Loading>}
    <RequestError error={summary.error} retry={() => void summary.refetch()} />
    {summary.data && !summary.isError && <ReportSummary value={summary.data} />}
    <TrendPanel trend={trends.data} pending={trends.isPending} error={trends.error} retry={() => void trends.refetch()} />
    {summary.data && !summary.isError && <Distributions value={summary.data} />}
    <section className="cc-surface cc-panel" aria-labelledby="workload-heading">
      <div className="cc-panel-title">
        <h2 id="workload-heading">处理人员负荷</h2>
        {workload.data?.pages[0]?.meta.asOf && <span className="cc-muted">统计于 <DateTime value={workload.data.pages[0].meta.asOf} /></span>}
      </div>
      <PagedContent query={workload} empty="此范围没有处理人员负荷数据。">{items =>
        <div className="report-table-region">
          <table aria-label="处理人员负荷数据">
            <thead><tr><th scope="col">处理人员</th><th scope="col">当前活跃分派</th><th scope="col">已解决周期</th></tr></thead>
            <tbody>{items.map(item => <tr key={item.membershipId}><th scope="row">{item.displayName}</th>
              <td>{item.activeAssigned}</td><td>{item.resolvedCycles}</td></tr>)}</tbody>
          </table>
        </div>
      }</PagedContent>
    </section>
  </div>
}

function AnalyticsFilters({ filters, onApply, onReset }: {
  filters: ReportFilters; onApply: (value: ReportFilters) => void; onReset: () => void;
}) {
  const { id, can, organization } = useOrganization()
  const includeInactive = can('category.manage')
  const categories = usePaged<Category>([...categoryRoot(id), 'analytics', includeInactive], tenantPath(id) + '/categories',
    can('category.read'), 20, includeInactive ? { includeInactive: 'true' } : {})
  const items = categories.data?.pages.flatMap(page => page.data) ?? []
  const [error, setError] = useState('')
  function apply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const values = new FormData(event.currentTarget)
    const from = String(values.get('from') ?? '')
    const to = String(values.get('to') ?? '')
    const categoryId = String(values.get('categoryId') ?? '')
    if (!validRange(from, to)) { setError('请选择有效的起止日期，统计范围最多为 90 天。'); return }
    setError('')
    onApply({ from, to, ...(categoryId ? { categoryId } : {}) })
  }
  return <form className="cc-surface cc-panel report-filters" aria-label="运营分析筛选" onSubmit={apply}>
    <div className="report-filter-grid">
      <div className="cc-field"><label htmlFor="analytics-from">开始日期</label>
        <Input id="analytics-from" type="date" name="from" defaultValue={filters.from} required /></div>
      <div className="cc-field"><label htmlFor="analytics-to">截止日期</label>
        <Input id="analytics-to" type="date" name="to" defaultValue={filters.to} required /></div>
      {can('category.read') && <div className="cc-field"><label htmlFor="analytics-category">工单分类</label>
        <select id="analytics-category" name="categoryId" defaultValue={filters.categoryId ?? ''}>
          <option value="">全部分类</option>
          {filters.categoryId && !items.some(item => item.id === filters.categoryId) &&
            <option value={filters.categoryId}>当前筛选分类</option>}
          {items.map(category => <option key={category.id} value={category.id}>{category.name}{!category.active ? '（已停用）' : ''}</option>)}
        </select></div>}
    </div>
    <p className="cc-muted">按 {organization.reportZone} 的自然日统计，截止日期当天 00:00 为结束边界。</p>
    <RequestError error={categories.error} retry={() => void categories.refetch()} />
    {error && <Alert showIcon type="error" title={error} />}
    <div className="cc-actions report-filter-actions">
      {categories.hasNextPage && <Button onClick={() => void categories.fetchNextPage()}
        loading={categories.isFetchingNextPage}>加载更多分类</Button>}
      <Button onClick={event => {
        event.currentTarget.closest('form')?.reset()
        setError('')
        onReset()
      }}>重置</Button>
      <Button type="primary" htmlType="submit">应用筛选</Button>
    </div>
  </form>
}

const numeric = new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 1 })
const percentage = new Intl.NumberFormat('zh-CN', { style: 'percent', maximumFractionDigits: 1 })

function ReportSummary({ value }: { value: Summary }) {
  const metrics = [
    ['已提交工单', value.totalSubmitted, '按首次正式提交时间'],
    ['未结案积压', value.backlog, '当前排队 ' + value.queued + ' · 处理中 ' + value.working],
    ['当前已完成', value.completed, '已解决或已关闭的工单'],
    ['已解决周期', value.resolvedCycles, '按解决完成时间，含重开后的各轮'],
  ] as const
  function minutes(value: number | null) {
    return value === null ? '暂无数据' : numeric.format(value) + ' 工作分钟'
  }
  return <>
    <section className="report-kpis" aria-label="核心运营指标">
      {metrics.map(([label, count, note]) => <article className="cc-surface report-kpi" aria-label={label} key={label}>
        <h2>{label}</h2><strong>{numeric.format(count)}</strong><small>{note}</small>
      </article>)}
    </section>
    <p className="cc-muted report-cancellations">已取消工单 {numeric.format(value.cancelled)}</p>
    <section className="cc-surface cc-panel" aria-labelledby="report-sla-heading">
      <div className="cc-panel-title">
        <h2 id="report-sla-heading">SLA 达成情况</h2>
        <span className="cc-muted">统计于 <DateTime value={value.asOf} timeZone={value.reportZone} /></span>
      </div>
      <div className="report-sla-grid">
        {([['首次响应 SLA', value.responseSla], ['解决 SLA', value.resolutionSla]] as const).map(([title, metric]) =>
          <article className="report-sla-metric" key={title}>
            <h3>{title}</h3>
            <p className="report-rate">{metric.rate === null ? '暂无数据' : percentage.format(metric.rate)}</p>
            {metric.rate !== null && <progress value={metric.rate} max={1} aria-label={title + '达成率'} />}
            <p className="cc-muted">达标 {metric.met} / 有效样本 {metric.eligible} · 超时 {metric.breached}</p>
          </article>)}
      </div>
      <dl className="report-timing">
        <div><dt>平均首次响应</dt><dd>{minutes(value.averageResponseWorkMinutes)}</dd></div>
        <div><dt>平均解决时间</dt><dd>{minutes(value.averageResolutionWorkMinutes)}</dd></div>
        <div><dt>解决时间中位数</dt><dd>{minutes(value.medianResolutionWorkMinutes)}</dd></div>
      </dl>
      <details className="report-explanation"><summary>统计口径</summary>
        <p>工单分布以统计期内首次提交的工单为范围，展示统计时点的状态。趋势按提交、解决或关闭发生的日期归集。</p>
        <p>首次响应按工单首次提交日归集。解决时效按周期开启日归集，每轮独立计算。达成率分母含已结算和开放但已超时的指标，排除不适用、尚未到期及超时前取消的未完成指标。</p>
      </details>
    </section>
  </>
}

function TrendPanel({ trend, pending, error, retry }: {
  trend?: Trend; pending: boolean; error: unknown; retry: () => void;
}) {
  const buckets = trend?.buckets ?? []
  const hasData = buckets.some(item => item.submitted > 0 || item.resolved > 0 || item.closed > 0)
  return <section className="cc-surface cc-panel" aria-labelledby="report-trend-heading">
    <h2 id="report-trend-heading">工单趋势</h2>
    <RequestError error={error} retry={retry} />
    {pending && <Loading>正在加载趋势…</Loading>}
    {!pending && !error && (hasData ? <>
      <Suspense fallback={<Loading>正在绘制趋势…</Loading>}><TrendChart buckets={buckets} /></Suspense>
      <details className="report-explanation">
        <summary>查看每日数据</summary>
        <div className="report-table-region">
          <table aria-label="每日工单趋势数据">
            <thead><tr><th scope="col">统计日期</th><th scope="col">已提交工单</th><th scope="col">已解决工单</th><th scope="col">已关闭工单</th></tr></thead>
            <tbody>{buckets.map(item => <tr key={item.date}><th scope="row">{item.date}</th>
              <td>{item.submitted}</td><td>{item.resolved}</td><td>{item.closed}</td></tr>)}</tbody>
          </table>
        </div>
      </details>
    </> : <EmptyState>所选范围内没有工单趋势数据。</EmptyState>)}
  </section>
}

function Distributions({ value }: { value: Summary }) {
  const groups = [
    ['状态分布', value.statusTotals.map(item => ({ label: statuses[item.status] ?? item.status, count: item.count }))],
    ['优先级分布', value.priorityTotals.map(item => ({ label: item.priority + ' ' + priorities[item.priority], count: item.count }))],
    ['分类分布', value.categoryTotals.map(item => ({ label: item.name, count: item.count }))],
  ] as const
  return <div className="report-distributions">
    {groups.map(([title, rows]) => {
      const positive = rows.filter(item => item.count > 0)
      const chartRows = title === '分类分布' ? [...positive].sort((a, b) => b.count - a.count).slice(0, 8) : positive
      return <section className="cc-surface cc-panel" aria-label={title} key={title}>
        <h2>{title}</h2>
        {positive.length ? <>
          <Suspense fallback={<Loading>正在绘制分布…</Loading>}><DistributionChart title={title} rows={chartRows} /></Suspense>
          {chartRows.length < positive.length && <p className="cc-muted">图中显示工单数量最多的 {chartRows.length} 个分类。</p>}
          <details className="report-explanation">
            <summary>{chartRows.length < positive.length ? '查看全部分类数据' : '查看明细数据'}</summary>
            <dl className="report-distribution-values">{positive.map((item, index) =>
              <div key={index}><dt>{item.label}</dt><dd>{item.count}</dd></div>)}</dl>
          </details>
        </> : <EmptyState>所选范围暂无数据。</EmptyState>}
      </section>
    })}
  </div>
}
