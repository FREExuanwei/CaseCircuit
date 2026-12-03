import { Alert, Button, Input, Modal } from 'antd'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { NavLink, Outlet, useOutletContext } from 'react-router'
import { sessionKey, usePaged, write } from '../../shared/api/workspace'
import type { Organization, Session, User } from '../../shared/api/workspace'
import { EmptyState, LoadMore, Loading, PageHeading, RequestError, StatusTag } from '../../shared/api/workspaceUi'
import { AuditList } from './OrganizationAdmin'

export function PlatformBoundary() {
  const client = useQueryClient()
  const session = client.getQueryData<Session>(sessionKey)
  if (!session?.platformAdmin) return <Alert showIcon type="warning" title="此页面仅供平台管理员使用。" />
  return <div className="cc-workspace">
    <nav className="cc-section-nav" aria-label="平台治理页面">
      <NavLink to="/platform/users">账户</NavLink>
      <NavLink to="/platform/tenants">组织</NavLink>
      <NavLink to="/platform/audit">平台审计日志</NavLink>
    </nav>
    <Outlet context={session.user.id} />
  </div>
}

function isUser(row: User | Organization): row is User { return 'email' in row }

export function PlatformDirectory({ account = false }: { account?: boolean }) {
  const client = useQueryClient()
  const user = useOutletContext<string>()
  const [selected, setSelected] = useState<User | Organization>()
  const [updated, setUpdated] = useState(false)
  const kind = account ? 'users' : 'tenants'
  const key = ['workspace', 'platform', kind]
  const path = '/platform/' + kind
  const data = usePaged<User | Organization>(key, path)
  const command = useMutation({
    mutationFn: (reason: string) => {
      if (!selected) throw new Error('A target is required.')
      return write('patch', path + '/' + encodeURIComponent(selected.id),
        { reason, status: selected.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE' })
    },
    onSuccess: async () => {
      setSelected(undefined)
      setUpdated(true)
      await client.invalidateQueries({ queryKey: ['workspace', 'platform'] })
    },
  })
  const rows = data.data?.pages.flatMap(page => page.data) ?? []
  return <>
    <PageHeading title={account ? '平台账户' : '平台组织'} />
    {updated && <Alert showIcon type="success" title="状态已更新。" />}
    <section className="cc-surface cc-panel">
      <RequestError error={data.error} retry={() => void data.refetch()} />
      {data.isPending ? <Loading /> : !data.isError && (rows.length === 0 ? <EmptyState>暂无记录。</EmptyState> :
        <ul className="cc-directory">{rows.map(row => <li key={row.id} className="cc-directory-row">
          <div><strong>{isUser(row) ? row.displayName : row.name}</strong>
            <p className="cc-muted">{isUser(row) ? row.email : row.slug}</p></div>
          <div className="cc-actions"><StatusTag status={row.status} />
            {row.id !== user && <Button size="small" danger={row.status === 'ACTIVE'} onClick={() => {
              command.reset()
              setSelected(row)
            }}>{row.status === 'ACTIVE' ? '停用' : '启用'}</Button>}</div>
        </li>)}</ul>)}
      <LoadMore {...data} />
    </section>
    <Modal open={Boolean(selected)} title={selected?.status === 'ACTIVE' ? '确认停用？' : '确认启用？'}
      footer={null} onCancel={() => { if (!command.isPending) setSelected(undefined) }} destroyOnHidden>
      <form className="cc-form" onSubmit={event => {
        event.preventDefault()
        command.mutate(String(new FormData(event.currentTarget).get('reason')))
      }}>
        {selected && <p>{isUser(selected) ? selected.displayName : selected.name}</p>}
        <div className="cc-field"><label htmlFor="governanceReason">变更理由</label>
          <Input.TextArea id="governanceReason" name="reason" required maxLength={500} rows={3} /></div>
        <RequestError error={command.error} />
        <Button type="primary" htmlType="submit" loading={command.isPending}>确认变更</Button>
      </form>
    </Modal>
  </>
}

export function PlatformAuditPage() {
  return <><PageHeading title="平台审计日志" />
    <AuditList queryKey={['workspace', 'platform', 'audit']} path="/platform/audit-logs" /></>
}
