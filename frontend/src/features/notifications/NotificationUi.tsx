import { Button } from 'antd'
import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { ApiError } from '../../shared/api/client'
import { tenantRoute, usePaged, write } from '../../shared/api/workspace'
import { RequestError } from '../../shared/api/workspaceUi'
import { DateTime, PagedContent } from '../tickets/TicketUi'
import { ticketRoute, useTicketMutation } from '../tickets/ticketApi'
import { notificationApi, notificationKey, notificationNames, useNotificationCount } from './notificationApi'
import type { Notification, NotificationScope } from './notificationApi'
import { useNotificationStream } from './useNotificationStream'
import './notifications.css'

export const notificationRoute = (id: string) => tenantRoute(id) + '/notifications'

export function NotificationBell({ scope }: { scope: NotificationScope }) {
  const count = useNotificationCount(scope, true)
  const forbidden = count.error instanceof ApiError && [401, 403, 404].includes(count.error.status ?? 0)
  const stream = useNotificationStream(scope, count.isFetched && !forbidden)
  const [expanded, setExpanded] = useState(false)
  const area = useRef<HTMLDivElement>(null)
  const trigger = useRef<HTMLButtonElement>(null)
  const location = useLocation()
  useEffect(() => { setExpanded(false) }, [location.pathname])
  useEffect(() => {
    if (!expanded) return
    function close(event: MouseEvent) {
      if (!area.current?.contains(event.target as Node)) setExpanded(false)
    }
    function onKey(event: KeyboardEvent) {
      if (event.key !== 'Escape') return
      setExpanded(false)
      trigger.current?.focus()
    }
    document.addEventListener('click', close)
    document.addEventListener('keydown', onKey)
    return () => {
      document.removeEventListener('click', close)
      document.removeEventListener('keydown', onKey)
    }
  }, [expanded])
  return <div className="notification-toolbar" ref={area}>
    <Link className="notification-entry" to={notificationRoute(scope.id)} aria-label="通知中心">
      <span className="notification-glyph" aria-hidden="true" />
      <span className="notification-entry-label">通知</span>
      {!forbidden && typeof count.data?.count === 'number' &&
        <span className="notification-count" aria-label={count.data.count + ' 条未读通知'} data-unread={count.data.count > 0}>
          {count.data.count > 99 ? '99+' : count.data.count}
        </span>}
    </Link>
    <button type="button" className="notification-chevron" ref={trigger} aria-label="最近通知"
      aria-expanded={expanded} aria-controls="notification-preview" onClick={() => setExpanded(value => !value)}>⌄</button>
    {expanded && <div id="notification-preview" className="cc-surface notification-popover">
      <div className="cc-panel-title"><h2>最近通知</h2><Link to={notificationRoute(scope.id)}>查看全部通知</Link></div>
      <p className="notification-stream-state" data-connected={stream === 'connected'}>
        {stream === 'connected' ? '实时更新已连接' : stream === 'connecting' ? '正在连接实时更新' : '实时更新暂不可用，仍可刷新通知。'}
      </p>
      <RecentNotifications scope={scope} compact />
    </div>}
  </div>
}

export function RecentNotifications({ scope, compact = false }: { scope: NotificationScope; compact?: boolean }) {
  const query = usePaged<Notification>([...notificationKey(scope), 'recent'], notificationApi(scope.id), true, 4)
  const recent = { ...query, hasNextPage: false }
  if (compact) return <PagedContent query={recent} empty="暂无通知。">{items =>
    <NotificationRows scope={scope} items={items} compact />
  }</PagedContent>
  return <section className="cc-surface cc-panel" aria-labelledby="recent-notifications-title">
    <div className="cc-panel-title"><h2 id="recent-notifications-title">最新通知</h2>
      <Link to={notificationRoute(scope.id)}>查看全部通知</Link></div>
    <PagedContent query={recent} empty="暂无通知。">{items => <NotificationRows scope={scope} items={items} compact />}</PagedContent>
  </section>
}

export function NotificationRows({ scope, items, compact = false }: {
  scope: NotificationScope; items: Notification[]; compact?: boolean;
}) {
  return <ul className="notification-list">
    {items.map(item => <NotificationRow scope={scope} item={item} compact={compact} key={item.id} />)}
  </ul>
}

function NotificationRow({ scope, item, compact }: { scope: NotificationScope; item: Notification; compact: boolean }) {
  const client = useQueryClient()
  const navigate = useNavigate()
  const link = ticketRoute(scope.id, item.ticketId)
  const mark = useTicketMutation(() => write<Notification>('put', notificationApi(scope.id) + '/' + encodeURIComponent(item.id) + '/read'))
  function markRead(open: boolean) {
    mark.run(undefined, () => {
      void client.invalidateQueries({ queryKey: notificationKey(scope) })
      if (open) navigate(link)
    })
  }
  const unread = !item.readAt && !mark.isSuccess
  return <li className="notification-row" data-unread={unread} data-type={item.type}>
    <div className="notification-row-main">
      <span className="notification-row-icon" aria-hidden="true">{item.type.startsWith('SLA_') ? '!' : '•'}</span>
      <div>
        <strong>{notificationNames[item.type] ?? '工单更新'}</strong>
        <p className="cc-muted"><DateTime value={item.createdAt} timeZone={scope.timeZone} /> <span className="notification-read-label">{unread ? '未读' : '已读'}</span></p>
      </div>
    </div>
    <div className="notification-row-actions">
      <Link className="notification-open" to={link} onClick={event => {
        if (!unread || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || event.button !== 0) return
        event.preventDefault()
        markRead(true)
      }}>{mark.isPending ? '正在标记…' : '查看工单'}</Link>
      {!compact && unread && <Button size="small" disabled={mark.isPending} onClick={() => markRead(false)}>标为已读</Button>}
    </div>
    {mark.isError && <RequestError error={mark.error} />}
  </li>
}
