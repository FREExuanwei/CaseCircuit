import { Alert, Button } from 'antd'
import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { usePaged, write } from '../../shared/api/workspace'
import { PageHeading, RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { PagedContent, TicketAccessDenied } from '../tickets/TicketUi'
import { useTicketMutation } from '../tickets/ticketApi'
import { notificationApi, notificationKey, notificationNames, useNotificationCount } from './notificationApi'
import type { Notification } from './notificationApi'
import { NotificationRows } from './NotificationUi'

const readFilters = [
  ['全部', ''], ['未读', 'true'], ['已读', 'false'],
] as const

export function NotificationPage() {
  const { can } = useOrganization()
  return can('notification.self') ? <NotificationCenter /> : <TicketAccessDenied />
}

function NotificationCenter() {
  const { id, access } = useOrganization()
  const scope = { id, membershipId: access.membershipId }
  const client = useQueryClient()
  const [notice, setNotice] = useState('')
  const [params, setParams] = useSearchParams()
  const readFilter = params.get('unread') ?? ''
  const type = params.get('type') ?? ''
  const filters: Record<string, string> = {}
  if (readFilter === 'true' || readFilter === 'false') filters.unread = readFilter
  if (Object.hasOwn(notificationNames, type)) filters.type = type
  const query = usePaged<Notification>([...notificationKey(scope), 'list', filters], notificationApi(id), true, 20, filters)
  const count = useNotificationCount(scope)
  const markAll = useTicketMutation(() => write<{ updatedCount: number }>('put', notificationApi(id) + '/read-all'))
  function markRead() {
    setNotice('')
    markAll.run(undefined, result => {
      setNotice(result.updatedCount > 0 ? '已将 ' + result.updatedCount + ' 条通知标为已读。' : '所有通知均已读。')
      void client.invalidateQueries({ queryKey: notificationKey(scope) })
    })
  }
  return <div className="ticket-page">
    <header className="ticket-page-header">
      <PageHeading title="通知中心">
        <Button onClick={markRead} loading={markAll.isPending} disabled={markAll.isPending || count.data?.count === 0}>
          全部标为已读
        </Button>
      </PageHeading>
      <p className="cc-muted">{count.data ? count.data.count + ' 条未读通知' : '查看组织内与你相关的工单更新。'}</p>
    </header>
    <RequestError error={markAll.error || count.error} retry={count.error ? () => void count.refetch() : undefined} />
    {notice && <Alert showIcon type="success" title={notice} />}
    <section className="cc-surface cc-panel" aria-label="通知列表">
      <div className="notification-filters">
        <nav className="cc-section-nav" aria-label="通知阅读状态">
          {readFilters.map(([label, value]) => {
            const next = new URLSearchParams(params)
            if (value) next.set('unread', value)
            else next.delete('unread')
            return <Link key={label} to={next.size ? '?' + next : '.'} aria-current={readFilter === value ? 'page' : undefined}>
              {label}
            </Link>
          })}
        </nav>
        <div className="cc-field">
          <label htmlFor="notification-type">通知类型</label>
          <select id="notification-type" value={filters.type ?? ''} onChange={event => {
            const next = new URLSearchParams(params)
            if (event.target.value) next.set('type', event.target.value)
            else next.delete('type')
            setParams(next)
          }}>
            <option value="">全部类型</option>
            {Object.entries(notificationNames).map(([value, label]) => <option value={value} key={value}>{label}</option>)}
          </select>
        </div>
      </div>
      <PagedContent query={query} empty={readFilter === 'true' ? '暂无未读通知。' : '暂无符合条件的通知。'}>{items =>
        <NotificationRows scope={scope} items={items} />
      }</PagedContent>
    </section>
  </div>
}
