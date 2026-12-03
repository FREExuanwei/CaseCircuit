import { useQuery } from '@tanstack/react-query'
import { read, tenantKey, tenantPath } from '../../shared/api/workspace'

export const notificationNames = {
  TICKET_SUBMITTED: '收到新工单', TICKET_ASSIGNED: '工单已分派', TICKET_TRANSFERRED: '工单已转交',
  TICKET_STARTED: '工单已开始处理', TICKET_WAITING: '工单正在等待反馈', TICKET_RESUMED: '工单已恢复处理',
  TICKET_RESOLVED: '工单已提交解决结果', TICKET_CLOSED: '工单已关闭', TICKET_CANCELLED: '工单已取消',
  TICKET_REOPENED: '工单已重开', PUBLIC_COMMENT: '收到公开回复', INTERNAL_COMMENT: '收到内部备注',
  SLA_WARNING: '工单临近 SLA 超时', SLA_BREACH: '工单已超时',
} as const

export type Notification = {
  id: string; ticketId: string; type: keyof typeof notificationNames; createdAt: string; readAt?: string | null;
}
export type NotificationScope = { id: string; membershipId: string; timeZone?: string }
export const notificationKey = ({ id, membershipId }: NotificationScope) => [...tenantKey(id), 'notifications', membershipId] as const
export const notificationApi = (id: string) => tenantPath(id) + '/notifications'

export function useNotificationCount(scope: NotificationScope, live = false) {
  return useQuery({
    queryKey: [...notificationKey(scope), 'count'],
    queryFn: ({ signal }) => read<{ count: number }>(notificationApi(scope.id) + '/unread-count', signal),
    staleTime: 10_000,
    refetchInterval: live ? 30_000 : undefined,
    refetchOnWindowFocus: true,
  })
}
