import { Alert, Button, Input, Modal, Tag } from 'antd'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Suspense, useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { createPortal } from 'react-dom'
import { Link, NavLink, Outlet, useNavigate, useParams } from 'react-router'
import { useTenantNavigation, useTenantToolbar } from '../../app/Shell'
import { NotificationBell } from '../notifications/NotificationUi'
import { organizationsKey, read, tenantKey, tenantPath, tenantRoute, usePaged, write } from '../../shared/api/workspace'
import type { Access, Organization } from '../../shared/api/workspace'
import { EmptyState, LoadMore, Loading, PageHeading, RequestError, roleLabel, StatusTag } from '../../shared/api/workspaceUi'
import { useOrganization } from './workspaceContext'
import type { Workspace } from './workspaceContext'

export function OrganizationList() {
  const organizations = usePaged<Organization>(organizationsKey, '/tenants')
  const [createVisible, setCreateVisible] = useState(false)
  const list = organizations.data?.pages.flatMap(page => page.data) ?? []
  return <div className="cc-workspace">
    <PageHeading title="我的组织">
      <Link to="/join" className="cc-action">接受邀请</Link>
      <Button type="primary" onClick={() => setCreateVisible(true)}>创建组织</Button>
    </PageHeading>
    <RequestError error={organizations.error} retry={() => void organizations.refetch()} />
    {organizations.isPending ? <Loading>正在加载组织…</Loading> : !organizations.isError && <>
      {list.length === 0 ? <EmptyState>尚未加入组织。可以创建组织，或使用管理员提供的邀请码加入。</EmptyState> :
        <ul className="cc-directory">
          {list.map(org => <li key={org.id} className="cc-surface cc-directory-row">
            <div><Link className="cc-row-title" to={tenantRoute(org.id)}>{org.name}</Link>
              <p className="cc-muted">{org.slug} · {org.reportZone}</p></div>
            <StatusTag status={org.status} />
          </li>)}
        </ul>}
      <LoadMore {...organizations} />
    </>}
    {createVisible && <CreateOrganization close={() => setCreateVisible(false)} />}
  </div>
}

function CreateOrganization({ close }: { close: () => void }) {
  const client = useQueryClient()
  const navigate = useNavigate()
  const [key, setKey] = useState(() => crypto.randomUUID())
  const create = useMutation({
    mutationFn: (body: Record<string, FormDataEntryValue>) => write<Organization>('post', '/tenants', body, key),
    onSuccess: async org => {
      await client.invalidateQueries({ queryKey: organizationsKey })
      close()
      navigate(tenantRoute(org.id))
    },
  })
  return <Modal open title="创建组织" footer={null} onCancel={() => { if (!create.isPending) close() }}>
    <form className="cc-form" onChange={() => { if (create.isError) setKey(crypto.randomUUID()) }}
      onSubmit={event => { event.preventDefault(); create.mutate(Object.fromEntries(new FormData(event.currentTarget))) }}>
      <div className="cc-field"><label htmlFor="orgName">组织名称</label>
        <Input id="orgName" name="name" required maxLength={120} /></div>
      <div className="cc-field"><label htmlFor="orgSlug">组织标识</label>
        <Input id="orgSlug" name="slug" required pattern="[a-z0-9]+(-[a-z0-9]+)*" maxLength={63}
          aria-describedby="slug-help" />
        <small id="slug-help">使用小写英文字母、数字和连字符。</small></div>
      <div className="cc-field"><label htmlFor="orgZone">报告时区</label>
        <Input id="orgZone" name="reportZone" required maxLength={80} defaultValue="Asia/Shanghai" /></div>
      <RequestError error={create.error} />
      <Button type="primary" htmlType="submit" loading={create.isPending}>创建组织</Button>
    </form>
  </Modal>
}

export function JoinOrganization() {
  const client = useQueryClient()
  const navigate = useNavigate()
  const [code, setCode] = useState('')
  const [key, setKey] = useState(() => crypto.randomUUID())
  const accept = useMutation({
    mutationFn: () => write<{ tenant: Organization }>('post', '/invitations/accept', { inviteCode: code.trim() }, key),
    onSuccess: async result => {
      await client.invalidateQueries({ queryKey: organizationsKey })
      navigate(tenantRoute(result.tenant.id))
    },
  })
  return <div className="cc-workspace">
    <PageHeading title="接受组织邀请" />
    <section className="cc-surface cc-panel">
      <p className="cc-muted">使用收到邀请的邮箱登录，然后输入组织管理员提供的邀请码。</p>
      <form className="cc-form" onSubmit={event => { event.preventDefault(); accept.mutate() }}>
        <div className="cc-field"><label htmlFor="inviteCode">邀请码</label>
          <Input id="inviteCode" value={code} required maxLength={100} autoComplete="off" onChange={event => {
            setCode(event.target.value)
            setKey(crypto.randomUUID())
          }} /></div>
        <RequestError error={accept.error} />
        <Button type="primary" htmlType="submit" loading={accept.isPending}>加入组织</Button>
      </form>
    </section>
  </div>
}

export function OrganizationBoundary() {
  const { tenantId } = useParams()
  return tenantId ? <OrganizationWorkspace key={tenantId} id={tenantId} /> : null
}

function OrganizationWorkspace({ id }: { id: string }) {
  const client = useQueryClient()
  const navigation = useTenantNavigation()
  const toolbar = useTenantToolbar()
  const orgs = usePaged<Organization>(organizationsKey, '/tenants')
  const navigate = useNavigate()
  const key = tenantKey(id)
  const access = useQuery({ queryKey: [...key, 'access'], refetchOnWindowFocus: true, refetchInterval: 30_000,
    queryFn: ({ signal }) => read<Access>(tenantPath(id) + '/me', signal) })
  const entered = Boolean(access.data && access.isFetchedAfterMount && !access.isError)
  const organization = useQuery({ queryKey: [...key, 'detail'], enabled: entered,
    queryFn: ({ signal }) => read<Organization>(tenantPath(id), signal) })
  const switching = useMutation({
    mutationFn: async (target: string) => {
      await client.fetchQuery({ queryKey: [...tenantKey(target), 'access'], staleTime: 0,
        queryFn: ({ signal }) => read<Access>(tenantPath(target) + '/me', signal) })
      return target
    },
    onSuccess: target => { navigate(tenantRoute(target)) },
  })
  useEffect(() => () => {
    const retired = tenantKey(id)
    void client.cancelQueries({ queryKey: retired }).then(() => client.removeQueries({ queryKey: retired, type: 'inactive' }))
  }, [client, id])

  if (access.isError || organization.isError) {
    return <div className="cc-workspace"><RequestError error={access.error || organization.error}
      retry={() => void (access.isError ? access.refetch() : organization.refetch())} />
      <Link to="/organizations">返回组织列表</Link></div>
  }
  if (!entered || !access.data || !organization.data) return <Loading>正在验证组织成员身份…</Loading>

  const permissions = access.data.permissionCodes
  const can = (permission: string) => permissions.includes(permission)
  const route = tenantRoute(id)
  const options = orgs.data?.pages.flatMap(page => page.data) ?? []
  return <div className="cc-workspace">
    {toolbar && can('notification.self') && createPortal(<NotificationBell
      scope={{ id, membershipId: access.data.membershipId, timeZone: organization.data.reportZone }} />, toolbar)}
    {navigation && createPortal(<>
      {can('ticket.read.self') && <NavLink to={route + '/tickets/mine'}><span className="nav-glyph ticket-glyph" aria-hidden="true" />我的工单</NavLink>}
      {can('ticket.read.assigned') && <NavLink to={route + '/tickets/assigned'}><span className="nav-glyph ticket-glyph" aria-hidden="true" />待处理工单</NavLink>}
      {can('ticket.read.tenant') && <NavLink to={route + '/tickets/queue'}><span className="nav-glyph ticket-glyph" aria-hidden="true" />工单管理</NavLink>}
      {can('analytics.read') && <NavLink to={route + '/analytics'}><span className="nav-glyph analytics-glyph" aria-hidden="true" />运营分析</NavLink>}
    </>, navigation)}
    <div className="cc-org-header">
      <nav className="cc-section-nav" aria-label="组织页面">
        <NavLink to={tenantRoute(id) + '/settings'}>组织管理</NavLink>
        {can('category.manage') && <NavLink to={tenantRoute(id) + '/admin/categories'}>工单分类</NavLink>}
        {can('sla.manage') && <NavLink to={route + '/admin/calendars'}>工作日历</NavLink>}
        {can('sla.manage') && <NavLink to={route + '/admin/sla'}>SLA 策略</NavLink>}
        {can('members.read') && <NavLink to={tenantRoute(id) + '/admin/members'}>成员管理</NavLink>}
        {can('roles.read') && <NavLink to={tenantRoute(id) + '/admin/roles'}>角色与权限</NavLink>}
        {can('audit.read') && <NavLink to={tenantRoute(id) + '/admin/audit'}>审计日志</NavLink>}
      </nav>
      <div className="cc-actions">
        <label htmlFor="orgSwitcher">切换组织</label>
        <select id="orgSwitcher" value={id} disabled={switching.isPending}
          onChange={event => { if (event.target.value !== id) switching.mutate(event.target.value) }}>
          {!options.some(item => item.id === id) && <option value={id}>{organization.data.name}</option>}
          {options.map(org => <option key={org.id} value={org.id}>{org.name}</option>)}
        </select>
        <LoadMore {...orgs} />
      </div>
    </div>
    <RequestError error={switching.error || orgs.error} retry={orgs.error ? () => void orgs.refetch() : undefined} />
    <Suspense fallback={<Loading>正在加载组织页面…</Loading>}>
      <Outlet context={{ id, organization: organization.data, access: access.data, can } satisfies Workspace} />
    </Suspense>
  </div>
}

export function OrganizationOverview() {
  const { id, organization, access, can } = useOrganization()
  const client = useQueryClient()
  const navigate = useNavigate()
  const [leaveOpen, setLeaveOpen] = useState(false)
  const update = useMutation({
    mutationFn: (body: Record<string, FormDataEntryValue>) => write<Organization>('patch', tenantPath(id), body),
    onSuccess: async org => {
      client.setQueryData([...tenantKey(id), 'detail'], org)
      await client.invalidateQueries({ queryKey: organizationsKey })
    },
  })
  const leave = useMutation({
    mutationFn: () => write<void>('post', tenantPath(id) + '/me/leave'),
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: organizationsKey })
      navigate('/organizations', { replace: true })
    },
  })

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    update.mutate(Object.fromEntries(new FormData(event.currentTarget)))
  }

  return <>
    <PageHeading title={organization.name}><StatusTag status={organization.status} /></PageHeading>
    <section className="cc-surface cc-panel">
      <div className="cc-panel-title"><h2>组织信息</h2><span className="cc-muted">{organization.slug}</span></div>
      {can('tenant.manage') ? <form className="cc-form" onSubmit={save}>
        <div className="cc-field"><label htmlFor="tenantName">组织名称</label>
          <Input id="tenantName" name="name" defaultValue={organization.name} required maxLength={120} /></div>
        <div className="cc-field"><label htmlFor="tenantZone">报告时区</label>
          <Input id="tenantZone" name="reportZone" defaultValue={organization.reportZone} required maxLength={80} /></div>
        <RequestError error={update.error} />
        {update.isSuccess && <Alert type="success" showIcon title="组织信息已保存。" />}
        <Button type="primary" htmlType="submit" loading={update.isPending}>保存组织信息</Button>
      </form> : <p className="cc-muted">报告时区 {organization.reportZone}</p>}
    </section>
    <section className="cc-surface cc-panel">
      <h2>我的角色</h2>
      <div className="cc-actions">{access.roleCodes.map(code => <Tag key={code}>{roleLabel(code)}</Tag>)}</div>
      {!access.roleCodes.includes('TENANT_OWNER') &&
        <Button danger onClick={() => { leave.reset(); setLeaveOpen(true) }}>退出组织</Button>}
    </section>
    <Modal open={leaveOpen} title="退出该组织？" okText="退出组织" cancelText="取消" okButtonProps={{ danger: true }}
      confirmLoading={leave.isPending} onOk={() => leave.mutate()} onCancel={() => setLeaveOpen(false)}>
      <p>退出后将失去此组织的访问权限，恢复成员身份需联系管理员。</p>
      <RequestError error={leave.error} />
    </Modal>
  </>
}
