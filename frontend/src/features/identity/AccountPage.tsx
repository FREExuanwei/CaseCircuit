import { Alert, Button, Input } from 'antd'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useLocation, useNavigate } from 'react-router'
import { organizationsKey, read, sessionKey, tenantPath, tenantRoute, usePaged, write } from '../../shared/api/workspace'
import type { Access, Organization, User } from '../../shared/api/workspace'
import { EmptyState, LoadMore, Loading, PageHeading, RequestError, roleLabel, StatusTag } from '../../shared/api/workspaceUi'
import { PasswordField } from './PasswordField'
import { useClearWorkspace, useSession } from './session'

export function AccountPage() {
  const session = useSession(false)
  const client = useQueryClient()
  const navigate = useNavigate()
  const clear = useClearWorkspace()
  const organizations = usePaged<Organization>(organizationsKey, '/tenants')
  const profile = useMutation({ mutationFn: (displayName: string) => write<User>('patch', '/users/me', { displayName }),
    onSuccess: () => void client.invalidateQueries({ queryKey: sessionKey }) })
  const password = useMutation({
    gcTime: 0,
    mutationFn: (body: Record<string, FormDataEntryValue>) => write<void>('post', '/users/me/change-password', body),
    onSuccess: async () => {
      await clear()
      navigate('/login', { replace: true, state: { passwordChanged: true } })
    },
  })
  const location = useLocation()
  const tenantId: unknown = location.state?.tenantId
  const membership = useQuery({ queryKey: ['workspace', 'account-membership', tenantId],
    enabled: typeof tenantId === 'string',
    queryFn: ({ signal }) => read<Access>(tenantPath(String(tenantId)) + '/me', signal),
  })
  if (!session.data) return null
  const { user } = session.data
  const memberships = organizations.data?.pages.flatMap(page => page.data) ?? []
  return <div className="cc-workspace">
    <PageHeading title="个人中心" />
    <section className="cc-surface cc-panel">
      <div className="cc-panel-title"><h2>账户资料</h2><StatusTag status={user.status} /></div>
      <form className="cc-form" onSubmit={event => {
        event.preventDefault()
        profile.mutate(String(new FormData(event.currentTarget).get('displayName')))
      }}>
        <div className="cc-field"><label htmlFor="accountEmail">登录邮箱</label>
          <Input id="accountEmail" readOnly value={user.email} /></div>
        <div className="cc-field"><label htmlFor="accountName">显示名称</label>
          <Input id="accountName" name="displayName" defaultValue={user.displayName} required maxLength={100} /></div>
        <RequestError error={profile.error} />
        {profile.isSuccess && <Alert showIcon type="success" title="资料已保存。" />}
        <Button htmlType="submit" type="primary" loading={profile.isPending}>保存资料</Button>
      </form>
    </section>
    <section className="cc-surface cc-panel">
      <h2>组织成员身份</h2>
      {typeof tenantId === 'string' && membership.isPending && <Loading>正在读取当前组织身份…</Loading>}
      {membership.data && <p>当前组织角色 {membership.data.roleCodes.map(roleLabel).join('、')}</p>}
      <RequestError error={membership.error} />
      <RequestError error={organizations.error} retry={() => void organizations.refetch()} />
      {organizations.isPending ? <Loading /> : memberships.length === 0 ? <EmptyState>尚未加入组织。</EmptyState> :
        <ul className="cc-link-list">{memberships.map(org => <li key={org.id}><Link to={tenantRoute(org.id)}>{org.name}</Link></li>)}</ul>}
      <LoadMore {...organizations} />
    </section>
    <section className="cc-surface cc-panel">
      <h2>修改密码</h2>
      <form className="cc-form" onSubmit={event => {
        event.preventDefault()
        password.mutate(Object.fromEntries(new FormData(event.currentTarget)))
      }}>
        <PasswordField id="currentPassword" label="当前密码" autoComplete="current-password" />
        <PasswordField id="newPassword" label="新密码" autoComplete="new-password" newPassword />
        <p className="cc-muted">至少 12 个字符。修改后需要在所有设备重新登录。</p>
        <RequestError error={password.error} />
        <Button htmlType="submit" type="primary" loading={password.isPending}>更新密码</Button>
      </form>
    </section>
  </div>
}
