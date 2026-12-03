import { Alert, Button, Input, Modal, Tag } from 'antd'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { tenantKey, tenantPath, usePaged, write } from '../../shared/api/workspace'
import type { Audit, Invitation, Member, Permission, Role } from '../../shared/api/workspace'
import { EmptyState, LoadMore, Loading, PageHeading, RequestError, roleLabel, StatusTag } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'

type MemberAction = { kind: 'roles' | 'status' | 'owner'; member: Member }
const delegatedRoles = ['TENANT_ADMIN', 'DISPATCHER', 'AGENT']

export function MembersPage() {
  const { id, access, can } = useOrganization()
  const client = useQueryClient()
  const [action, setAction] = useState<MemberAction>()
  const [updated, setUpdated] = useState(false)
  const members = usePaged<Member>([...tenantKey(id), 'members'], tenantPath(id) + '/members', can('members.read'))
  if (!can('members.read')) return <Alert showIcon type="warning" title="当前角色没有查看成员的权限。" />
  const rows = members.data?.pages.flatMap(page => page.data) ?? []
  const owner = access.roleCodes.includes('TENANT_OWNER')
  return <>
    <PageHeading title="成员管理" />
    {updated && <Alert showIcon type="success" title="成员信息已更新。" />}
    <section className="cc-surface cc-panel">
      <h2>组织成员</h2>
      <RequestError error={members.error} retry={() => void members.refetch()} />
      {members.isPending ? <Loading /> : !members.isError && (rows.length === 0 ? <EmptyState>暂无成员。</EmptyState> :
        <ul className="cc-directory">
          {rows.map(member => {
            const other = member.id !== access.membershipId
            const manageable = other && !member.roleCodes.includes('TENANT_OWNER')
              && (owner || !member.roleCodes.includes('TENANT_ADMIN'))
            return <li key={member.id} className="cc-directory-row">
              <div><strong>{member.displayName}</strong>
                <div className="cc-actions">{member.roleCodes.map(role => <Tag key={role}>{roleLabel(role)}</Tag>)}</div>
              </div>
              <div className="cc-actions">
                <StatusTag status={member.status} />
                {manageable && can('roles.assign') && <Button size="small"
                  onClick={() => setAction({ kind: 'roles', member })}>编辑角色</Button>}
                {manageable && can('members.manage') && <Button size="small" danger={member.status === 'ACTIVE'}
                  onClick={() => setAction({ kind: 'status', member })}>{member.status === 'ACTIVE' ? '停用成员' : '启用成员'}</Button>}
                {other && member.status === 'ACTIVE' && can('tenant.owner.transfer') && <Button size="small"
                  onClick={() => setAction({ kind: 'owner', member })}>转让所有权</Button>}
              </div>
            </li>
          })}
        </ul>)}
      <LoadMore {...members} />
    </section>
    {can('members.manage') && <InvitationPanel />}
    {action && <MemberDialog action={action} cancel={() => setAction(undefined)} done={async () => {
      setAction(undefined)
      setUpdated(true)
      await client.invalidateQueries({ queryKey: tenantKey(id) })
    }} />}
  </>
}

function MemberDialog({ action, cancel, done }: { action: MemberAction; cancel: () => void; done: () => Promise<void> }) {
  const { id, can } = useOrganization()
  const [key, setKey] = useState(() => crypto.randomUUID())
  const { member, kind } = action
  const title = kind === 'roles' ? '编辑角色' : kind === 'owner' ? '转让组织所有权' :
    member.status === 'ACTIVE' ? '停用成员' : '启用成员'
  const save = useMutation({
    mutationFn: (form: FormData) => {
      const reason = String(form.get('reason')).trim()
      const base = tenantPath(id)
      const path = base + '/members/' + encodeURIComponent(member.id)
      if (kind === 'roles') {
        return write('put', path + '/roles', { roleCodes: form.getAll('roles'), reason })
      }
      if (kind === 'owner') {
        return write('post', base + '/transfer-owner', { membershipId: member.id, reason }, key)
      }
      return write('patch', path, { status: member.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE', reason })
    },
    onSuccess: done,
  })
  return <Modal open title={title} footer={null} onCancel={() => { if (!save.isPending) cancel() }}>
    <form className="cc-form" onChange={() => { if (save.isError) setKey(crypto.randomUUID()) }} onSubmit={event => {
      event.preventDefault()
      save.mutate(new FormData(event.currentTarget))
    }}>
      <p>{member.displayName}</p>
      {kind === 'owner' && <Alert type="warning" title="转让后，你将立即失去组织所有者权限。" showIcon />}
      {kind === 'roles' && <fieldset className="cc-fieldset"><legend>可分配角色</legend>
        <p className="cc-muted">请求者是每位成员的基础角色。</p>
        {delegatedRoles.filter(role => role !== 'TENANT_ADMIN' || can('tenant.owner.transfer')).map(role =>
          <label key={role}><input type="checkbox" name="roles" value={role}
            defaultChecked={member.roleCodes.includes(role)} /> {roleLabel(role)}</label>)}
      </fieldset>}
      <div className="cc-field"><label htmlFor="memberReason">变更理由</label>
        <Input.TextArea id="memberReason" name="reason" required maxLength={500} rows={3} /></div>
      <RequestError error={save.error} />
      <Button htmlType="submit" type="primary" danger={kind !== 'roles'} loading={save.isPending}>确认{title}</Button>
    </form>
  </Modal>
}

function InvitationPanel() {
  const { id } = useOrganization()
  const client = useQueryClient()
  const [selected, setSelected] = useState<Invitation>()
  const [inviteCode, setInviteCode] = useState<string>()
  const invitationsKey = [...tenantKey(id), 'invitations']
  const path = tenantPath(id) + '/invitations'
  const invitations = usePaged<Invitation>(invitationsKey, path)
  const issue = useMutation({
    gcTime: 0,
    mutationFn: (email: string) => write<Invitation & { inviteCode: string }>('post', path, { email }),
    onSuccess: async record => {
      setInviteCode(record.inviteCode)
      await client.invalidateQueries({ queryKey: invitationsKey })
    },
  })
  const revoke = useMutation({
    mutationFn: (invitation: Invitation) => write<void>('delete', path + '/' + encodeURIComponent(invitation.id)),
    onSuccess: async () => {
      setSelected(undefined)
      await client.invalidateQueries({ queryKey: invitationsKey })
    },
  })
  const rows = invitations.data?.pages.flatMap(page => page.data) ?? []
  return <section className="cc-surface cc-panel">
    <h2>组织邀请</h2>
    <form className="cc-inline-form" onSubmit={event => {
      event.preventDefault()
      issue.mutate(String(new FormData(event.currentTarget).get('email')))
    }}>
      <div className="cc-field"><label htmlFor="inviteEmail">受邀邮箱</label>
        <Input id="inviteEmail" name="email" type="email" maxLength={254} required /></div>
      <Button htmlType="submit" type="primary" loading={issue.isPending}>生成邀请码</Button>
    </form>
    <RequestError error={issue.error} />
    {inviteCode && <Alert type="success" showIcon title="邀请已创建" description={<div className="cc-field">
      <label htmlFor="issuedCode">请将此一次性邀请码交给受邀人。</label>
      <Input readOnly id="issuedCode" value={inviteCode} onFocus={event => event.currentTarget.select()} />
      <Button size="small" onClick={() => { setInviteCode(undefined); issue.reset() }}>隐藏邀请码</Button>
    </div>} />}
    <RequestError error={invitations.error} retry={() => void invitations.refetch()} />
    {invitations.isPending ? <Loading /> : !invitations.isError && (rows.length === 0 ? <EmptyState>暂无邀请。</EmptyState> :
      <ul className="cc-directory">{rows.map(invitation => <li key={invitation.id} className="cc-directory-row">
        <div><strong>{invitation.email}</strong><p className="cc-muted">到期 {new Date(invitation.expiresAt).toLocaleString()}</p></div>
        <div className="cc-actions"><StatusTag status={invitation.status} />
          {invitation.status === 'PENDING' && <Button size="small" danger
            onClick={() => { revoke.reset(); setSelected(invitation) }}>撤回邀请</Button>}</div>
      </li>)}</ul>)}
    <LoadMore {...invitations} />
    <Modal open={Boolean(selected)} title="撤回此邀请？" okText="撤回邀请" cancelText="取消"
      confirmLoading={revoke.isPending} onCancel={() => setSelected(undefined)} onOk={() => selected && revoke.mutate(selected)}>
      <p>{selected?.email}</p><RequestError error={revoke.error} />
    </Modal>
  </section>
}

export function RolesPage() {
  const { id, can } = useOrganization()
  const allowed = can('roles.read')
  const roles = usePaged<Role>([...tenantKey(id), 'roles'], tenantPath(id) + '/roles', allowed, 50)
  const permissions = usePaged<Permission>([...tenantKey(id), 'permissions'], tenantPath(id) + '/permissions', allowed, 50)
  if (!allowed) return <Alert showIcon type="warning" title="当前角色没有查看角色目录的权限。" />
  const names = new Map(permissions.data?.pages.flatMap(page => page.data).map(p => [p.code, p.description]))
  const rows = roles.data?.pages.flatMap(page => page.data) ?? []
  return <>
    <PageHeading title="角色与权限" />
    <section className="cc-surface cc-panel">
      <h2>内置组织角色</h2>
      <p className="cc-muted">打开角色可查看授予的权限。成员角色可在成员管理中分配或撤销。</p>
      <RequestError error={roles.error || permissions.error} retry={() => { void roles.refetch(); void permissions.refetch() }} />
      {(roles.isPending || permissions.isPending) && <Loading />}
      {!roles.isPending && !roles.isError && rows.length === 0 && <EmptyState>暂无角色。</EmptyState>}
      {rows.map(role => <details className="cc-role-detail" key={role.code}>
        <summary><strong>{roleLabel(role.code)}</strong><span className="cc-muted">{role.permissionCodes.length} 项权限</span></summary>
        <dl>{role.permissionCodes.map(code => <div key={code}><dt>{code}</dt><dd>{names.get(code) ?? code}</dd></div>)}</dl>
      </details>)}
      <LoadMore {...roles} />
    </section>
  </>
}

export function AuditList({ queryKey, path, enabled = true }: { queryKey: readonly unknown[]; path: string; enabled?: boolean }) {
  const audit = usePaged<Audit>(queryKey, path, enabled)
  if (!enabled) return <Alert showIcon type="warning" title="当前角色没有查看审计记录的权限。" />
  const rows = audit.data?.pages.flatMap(page => page.data) ?? []
  return <section className="cc-surface cc-panel">
    <RequestError error={audit.error} retry={() => void audit.refetch()} />
    {audit.isPending ? <Loading /> : !audit.isError && (rows.length === 0 ? <EmptyState>暂无审计记录。</EmptyState> :
      <ul className="cc-directory">{rows.map(row => <li key={row.id} className="cc-directory-row">
        <div><strong>{row.action}</strong><p className="cc-muted">请求 ID {row.requestId}</p></div>
        <span>{new Date(row.occurredAt).toLocaleString()}</span>
      </li>)}</ul>)}
    <LoadMore {...audit} />
  </section>
}

export function OrganizationAuditPage() {
  const { id, can } = useOrganization()
  return <><PageHeading title="组织审计日志" />
    <AuditList queryKey={[...tenantKey(id), 'audit']} path={tenantPath(id) + '/audit-logs'} enabled={can('audit.read')} /></>
}
