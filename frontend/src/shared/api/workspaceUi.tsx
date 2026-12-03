import { Alert, Button, Tag } from 'antd'
import type { ReactNode } from 'react'
import { requestErrorInfo } from './requestFeedback'

export function RequestError({ error, retry, login = false }: { error: unknown; retry?: () => void; login?: boolean }) {
  if (!error) return null
  const { message, requestId } = requestErrorInfo(error, login)
  return <Alert type="error" showIcon title={message}
    description={requestId ? '请求 ID ' + requestId : undefined}
    action={retry ? <Button size="small" onClick={retry}>重试</Button> : undefined} />
}

export function Loading({ children = '正在加载…' }: { children?: ReactNode }) {
  return <p className="cc-inline-state" role="status">{children}</p>
}

export function EmptyState({ children }: { children: ReactNode }) {
  return <p className="cc-inline-state">{children}</p>
}

const statusNames: Record<string, string> = {
  ACTIVE: '启用', DISABLED: '停用', PENDING: '待接受', ACCEPTED: '已接受', REVOKED: '已撤回', EXPIRED: '已过期',
}

export function StatusTag({ status }: { status: string }) {
  return <Tag color={status === 'ACTIVE' || status === 'ACCEPTED' ? 'success' : undefined}>
    {statusNames[status] ?? status}
  </Tag>
}

const roles: Record<string, string> = {
  TENANT_OWNER: '组织所有者', TENANT_ADMIN: '组织管理员', DISPATCHER: '调度员', AGENT: '处理人员', REQUESTER: '请求者',
}
export const roleLabel = (code: string) => roles[code] ?? code

export function LoadMore({ hasNextPage, isFetchingNextPage, fetchNextPage }: {
  hasNextPage: boolean; isFetchingNextPage: boolean; fetchNextPage: () => unknown
}) {
  return hasNextPage && <Button onClick={() => void fetchNextPage()} loading={isFetchingNextPage}>加载更多</Button>
}

export function PageHeading({ title, children }: { title: string; children?: ReactNode }) {
  return <div className="cc-page-heading"><h1>{title}</h1>{children && <div className="cc-actions">{children}</div>}</div>
}
