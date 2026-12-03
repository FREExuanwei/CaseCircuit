import { Alert, Button, Input } from 'antd'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { useSearchParams } from 'react-router'
import { tenantKey, tenantPath, usePaged } from '../../shared/api/workspace'
import { PageHeading, RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { riskNames } from '../sla/slaApi'
import { NewTicketLink, PagedContent, TicketAccessDenied, TicketTable } from './TicketUi'
import { categoryRoot, priorities, scopes, statuses, ticketRoot, ticketUrl } from './ticketApi'
import type { Assignee, Category, Scope, Ticket } from './ticketApi'

const sortOptions = {
  updatedDesc: '最近更新', updatedAsc: '最早更新', createdDesc: '最新创建', createdAsc: '最早创建',
}
const fields = ['q', 'status', 'priority', 'categoryId', 'assigneeId', 'createdFrom', 'createdTo', 'sort', 'slaRisk']
const riskFilters = Object.keys(riskNames) as Array<keyof typeof riskNames>

function nextDay(date: string) {
  const time = new Date(date + 'T00:00:00Z')
  if (Number.isNaN(time.getTime())) return date
  time.setUTCDate(time.getUTCDate() + 1)
  return time.toISOString().split('T')[0]
}

export function TicketListPage({ scope }: { scope: Scope }) {
  const { can } = useOrganization()
  return can(scopes[scope].permission) ? <TicketList key={scope} scope={scope} /> : <TicketAccessDenied />
}

function TicketList({ scope }: { scope: Scope }) {
  const { id, can, access } = useOrganization()
  const [params, setParams] = useSearchParams()
  const canFilterAssignee = can('ticket.assignee.read')
  const canReadSla = can('sla.read')
  const filters = Object.fromEntries(fields.flatMap(key => {
    const value = params.get(key)?.trim()
    if (!value || (key === 'assigneeId' && !canFilterAssignee)
      || (key === 'slaRisk' && (!canReadSla || !riskFilters.some(risk => risk === value)))
      || (key === 'sort' && value === 'slaDueAsc' && !canReadSla)) return []
    return [[key, key === 'createdTo' ? nextDay(value) : value]]
  }))
  const tickets = usePaged<Ticket>([...ticketRoot(id), 'list', scope, filters, access.permissionCodes],
    ticketUrl(id), true, 20, { scope, ...filters }, canReadSla ? 30_000 : undefined)
  return <div className="ticket-page">
    <header className="ticket-page-header">
      <PageHeading title={scopes[scope].label}><NewTicketLink /></PageHeading>
      <p className="cc-muted">{scopes[scope].description}</p>
    </header>
    <TicketFilters key={params.toString()} params={params} onApply={setParams} />
    <section className="cc-surface cc-panel ticket-table-panel" aria-label="筛选结果" aria-busy={tickets.isFetching}>
      <PagedContent query={tickets} empty={params.size > 0 ? '没有符合筛选条件的工单。' : '当前列表暂无工单。'}>
        {items => <>
          <div className="ticket-result-count" aria-live="polite">已显示 {items.length} 条工单</div>
          <TicketTable items={items} showSla={canReadSla} />
        </>}
      </PagedContent>
    </section>
  </div>
}

function TicketFilters({ params, onApply }: { params: URLSearchParams; onApply: (params: URLSearchParams) => void }) {
  const { id, can, access } = useOrganization()
  const [invalidDates, setInvalidDates] = useState(false)
  const categories = usePaged<Category>([...categoryRoot(id), 'active'], tenantPath(id) + '/categories', can('category.read'))
  const showAssignees = can('ticket.assignee.read')
  const assignees = usePaged<Assignee>([...tenantKey(id), 'assignees', access.permissionCodes],
    tenantPath(id) + '/assignees', showAssignees)
  const selectedCategory = params.get('categoryId')
  const selectedAssignee = params.get('assigneeId')
  const categoryItems = categories.data?.pages.flatMap(page => page.data) ?? []
  const assigneeItems = assignees.data?.pages.flatMap(page => page.data) ?? []
  const hasMoreOptions = categories.hasNextPage || assignees.hasNextPage

  function apply(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const next = new URLSearchParams()
    for (const [key, value] of new FormData(event.currentTarget)) {
      const cleaned = String(value).trim()
      if (cleaned && !(key === 'sort' && cleaned === 'updatedDesc')) next.set(key, cleaned)
    }
    const from = next.get('createdFrom')
    const to = next.get('createdTo')
    if (from && to && from > to) { setInvalidDates(true); return }
    setInvalidDates(false)
    onApply(next)
  }

  return <form className="cc-surface cc-panel ticket-filter" onSubmit={apply} aria-label="工单筛选">
    <div className="ticket-filter-grid">
      <div className="cc-field ticket-search"><label htmlFor="ticket-filter-q">关键词</label>
        <Input id="ticket-filter-q" name="q" type="search" placeholder="搜索工单编号、标题或描述" maxLength={120}
          defaultValue={params.get('q') ?? ''} /></div>
      <div className="cc-field"><label htmlFor="ticket-filter-status">状态</label>
        <select id="ticket-filter-status" name="status" defaultValue={params.get('status') ?? ''}>
          <option value="">全部状态</option>
          {Object.entries(statuses).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select></div>
      <div className="cc-field"><label htmlFor="ticket-filter-priority">优先级</label>
        <select id="ticket-filter-priority" name="priority" defaultValue={params.get('priority') ?? ''}>
          <option value="">全部优先级</option>
          {Object.entries(priorities).map(([value, label]) => <option key={value} value={value}>{value} {label}</option>)}
        </select></div>
      {can('category.read') && <div className="cc-field"><label htmlFor="ticket-filter-category">分类</label>
        <select id="ticket-filter-category" name="categoryId" defaultValue={selectedCategory ?? ''}>
          <option value="">全部分类</option>
          {selectedCategory && !categoryItems.some(item => item.id === selectedCategory) && <option value={selectedCategory}>当前选定分类</option>}
          {categoryItems.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
        </select></div>}
      {showAssignees && <div className="cc-field"><label htmlFor="ticket-filter-assignee">处理人员</label>
        <select id="ticket-filter-assignee" name="assigneeId" defaultValue={selectedAssignee ?? ''}>
          <option value="">全部处理人员</option>
          {selectedAssignee && !assigneeItems.some(item => item.membershipId === selectedAssignee)
            && <option value={selectedAssignee}>当前选定人员</option>}
          {assigneeItems.map(item => <option key={item.membershipId} value={item.membershipId}>{item.displayName}</option>)}
        </select></div>}
      <div className="cc-field"><label htmlFor="ticket-filter-from">创建起日</label>
        <Input id="ticket-filter-from" name="createdFrom" type="date" defaultValue={params.get('createdFrom') ?? ''} /></div>
      <div className="cc-field"><label htmlFor="ticket-filter-to">创建截止日</label>
        <Input id="ticket-filter-to" name="createdTo" type="date" defaultValue={params.get('createdTo') ?? ''} /></div>
      <div className="cc-field"><label htmlFor="ticket-filter-sort">排序</label>
        <select id="ticket-filter-sort" name="sort" defaultValue={params.get('sort') ?? 'updatedDesc'}>
          {Object.entries(sortOptions).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
          {can('sla.read') && <option value="slaDueAsc">SLA 截止时间最近</option>}
        </select></div>
      {can('sla.read') && <div className="cc-field"><label htmlFor="ticket-filter-sla">SLA 状态</label>
        <select id="ticket-filter-sla" name="slaRisk" defaultValue={params.get('slaRisk') ?? ''}>
          <option value="">全部时效状态</option>
          {riskFilters.map(risk => <option key={risk} value={risk}>{riskNames[risk]}</option>)}
        </select></div>}
    </div>
    {invalidDates && <Alert type="error" showIcon title="创建截止日必须等于或晚于起日。" />}
    <RequestError error={categories.error} retry={() => void categories.refetch()} />
    <RequestError error={assignees.error} retry={() => void assignees.refetch()} />
    <div className="cc-actions ticket-filter-footer">
      <span className="cc-muted">日期按 UTC 筛选，含起日和截止日。</span>
      <Button onClick={event => {
        event.currentTarget.closest('form')?.reset()
        setInvalidDates(false)
        onApply(new URLSearchParams())
      }}>清除筛选</Button>
      <Button type="primary" htmlType="submit">应用筛选</Button>
    </div>
    {hasMoreOptions && <div className="cc-actions">
      {categories.hasNextPage && <Button onClick={() => void categories.fetchNextPage()}
        loading={categories.isFetchingNextPage}>加载更多分类</Button>}
      {assignees.hasNextPage && <Button onClick={() => void assignees.fetchNextPage()}
        loading={assignees.isFetchingNextPage}>加载更多处理人员</Button>}
    </div>}
  </form>
}
