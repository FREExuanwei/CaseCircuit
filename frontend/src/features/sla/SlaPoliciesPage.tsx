import { Alert, Button, Input } from 'antd'
import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link } from 'react-router'
import { tenantRoute, usePaged } from '../../shared/api/workspace'
import { Loading, PageHeading, RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { DateTime, PagedContent, TicketAccessDenied, TicketPriority } from '../tickets/TicketUi'
import { priorities } from '../tickets/ticketApi'
import type { Priority } from '../tickets/ticketApi'
import { calendarApi, calendarKey, policiesKey, policyApi } from './slaApi'
import type { BusinessCalendar, Policy, PolicyDraft, RetirePolicy } from './slaApi'
import { RevisionDialog, useRevisionPublication, ValidationFeedback } from './RevisionUi'

const priorityCodes = ['P1', 'P2', 'P3', 'P4'] as const

export function SlaPoliciesPage() {
  const { can } = useOrganization()
  return can('sla.manage') ? <PolicyManagement /> : <TicketAccessDenied />
}

function PolicyManagement() {
  const { id } = useOrganization()
  const client = useQueryClient()
  const active = usePaged<Policy>([...policiesKey(id), 'active'], policyApi(id), true, 20, { active: 'true' })
  const history = usePaged<Policy>([...policiesKey(id), 'history'], policyApi(id), true, 20, { active: 'false' })
  const calendars = usePaged<BusinessCalendar>(calendarKey(id), calendarApi(id))
  const calendarList = calendars.data?.pages.flatMap(page => page.data) ?? []
  const items = active.data?.pages.flatMap(page => page.data) ?? []
  const missing = priorityCodes.filter(priority => !items.some(policy => policy.priority === priority))
  const [editing, setEditing] = useState<{ policy?: Policy; priority?: Priority } | null>(null)
  const [retiring, setRetiring] = useState<Policy | null>(null)
  const [notice, setNotice] = useState('')
  async function refresh() {
    await client.invalidateQueries({ queryKey: policiesKey(id) })
    setEditing(null)
    setRetiring(null)
  }
  return <div className="ticket-page">
    <header className="ticket-page-header">
      <PageHeading title="SLA 策略">
        {missing.length > 0 && !active.isPending && !active.isError &&
          <Button type="primary" onClick={() => setEditing({})}>新建策略</Button>}
      </PageHeading>
      <p className="cc-muted">为每个优先级配置响应和解决预算。发布新版本及停用只影响之后选择策略的工单。</p>
    </header>
    {notice && <Alert type="success" showIcon title={notice} />}
    <section className="cc-surface cc-panel" aria-labelledby="sla-current-policies">
      <h2 id="sla-current-policies">当前生效策略</h2>
      <RequestError error={active.error} retry={() => void active.refetch()} />
      {active.isPending ? <Loading>正在加载策略…</Loading> : !active.isError &&
        <ul className="cc-directory">
          {priorityCodes.map(priority => {
            const policy = items.find(item => item.priority === priority)
            return <li className="sla-directory-row" key={priority}>
              {policy ? <>
                <div className="cc-panel-title">
                  <PolicyHeading policy={policy} />
                  <div className="cc-actions">
                    <Button aria-label={'编辑 ' + priority + ' 策略'} onClick={() => setEditing({ policy })}>编辑并发布</Button>
                    <Button aria-label={'停用 ' + priority + ' 策略'} onClick={() => setRetiring(policy)}>停用</Button>
                  </div>
                </div>
                <PolicyDetails policy={policy} calendars={calendarList} />
              </> : <div className="cc-panel-title">
                <div className="cc-actions"><TicketPriority priority={priority} /><span className="cc-muted">未启用</span></div>
                <Button aria-label={'启用 ' + priority + ' 策略'} onClick={() => setEditing({ priority })}>配置并启用</Button>
              </div>}
            </li>
          })}
        </ul>}
    </section>
    <section className="cc-surface cc-panel" aria-labelledby="sla-past-policies">
      <h2 id="sla-past-policies">历史版本</h2>
      <PagedContent query={history} empty="暂无历史版本。">{policies => <ul className="cc-directory">
        {policies.map(policy => <li className="sla-directory-row" key={policy.id}>
          <PolicyHeading policy={policy} />
          <PolicyDetails policy={policy} calendars={calendarList} />
        </li>)}
      </ul>}</PagedContent>
    </section>
    {editing && <PolicyEditor original={editing.policy} initialPriority={editing.priority} available={missing}
      close={() => setEditing(null)} refresh={refresh} onPublished={policy => {
        setNotice(policy.name + ' 的版本 ' + policy.revision + ' 已发布。')
        void refresh()
      }} />}
    {retiring && <RetireDialog policy={retiring} close={() => setRetiring(null)} refresh={refresh}
      onRetired={policy => {
        setNotice(policy.name + ' 已停用。')
        void refresh()
      }} />}
  </div>
}

function PolicyHeading({ policy }: { policy: Policy }) {
  return <div className="sla-policy-heading">
    <strong className="cc-row-title">{policy.name}</strong>
    <div className="cc-actions"><TicketPriority priority={policy.priority} />
      <span className="cc-muted">版本 {policy.revision}</span>
      <span className="sla-badge" data-tone={policy.active ? 'success' : 'neutral'}>{policy.active ? '生效中' : '已停用'}</span></div>
  </div>
}

function PolicyDetails({ policy, calendars }: { policy: Policy; calendars: BusinessCalendar[] }) {
  const { id } = useOrganization()
  const calendar = calendars.find(item => item.id === policy.calendarId)
  return <details className="sla-configuration-preview">
    <summary>策略详情</summary>
    <dl className="sla-policy-values">
      <div><dt>工作日历</dt><dd><Link to={tenantRoute(id) + '/admin/calendars'}>
        {calendar ? calendar.key + ' · 版本 ' + calendar.revision : '查看关联日历'}
      </Link></dd></div>
      <div><dt>首次响应</dt><dd>{policy.responseMinutes} 工作分钟</dd></div>
      <div><dt>解决时效</dt><dd>{policy.resolutionMinutes} 工作分钟</dd></div>
      <div><dt>预警阈值</dt><dd>{policy.warningPct}%</dd></div>
      <div><dt>生效时间</dt><dd><DateTime value={policy.effectiveAt} /></dd></div>
      {policy.retiredAt && <div><dt>停用时间</dt><dd><DateTime value={policy.retiredAt} /></dd></div>}
    </dl>
  </details>
}

function PolicyEditor({ original, initialPriority, available, close, refresh, onPublished }: {
  original?: Policy; initialPriority?: Priority; available: readonly Priority[]; close: () => void;
  refresh: () => Promise<void>; onPublished: (policy: Policy) => void;
}) {
  const { id } = useOrganization()
  const [priority, setPriority] = useState<Priority>(original?.priority ?? initialPriority ?? available[0] ?? 'P3')
  const lookup = usePaged<Policy>([...policiesKey(id), 'latest', priority], policyApi(id), !original,
    1, { priority, latest: 'true' })
  const previous = original ?? lookup.data?.pages[0]?.data[0]
  const calendars = usePaged<BusinessCalendar>(calendarKey(id), calendarApi(id))
  const items = calendars.data?.pages.flatMap(page => page.data) ?? []
  const selectedCalendar = previous?.calendarId
  const [formError, setFormError] = useState('')
  const publication = useRevisionPublication<Policy, PolicyDraft>(policyApi(id), onPublished)

  function preview(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if ((!original && (lookup.isPending || lookup.isError)) || calendars.isError) return
    const input = new FormData(event.currentTarget)
    const name = String(input.get('name') ?? '').trim()
    const calendarId = String(input.get('calendarId') ?? '')
    const responseMinutes = Number(input.get('responseMinutes'))
    const resolutionMinutes = Number(input.get('resolutionMinutes'))
    const warningPct = Number(input.get('warningPct'))
    if (!name) { setFormError('请输入策略名称。'); return }
    if (!calendarId) { setFormError('请选择工作日历版本。'); return }
    if (![responseMinutes, resolutionMinutes].every(value => Number.isInteger(value) && value > 0 && value <= 525_600)) {
      setFormError('工作分钟预算必须为 1 至 525,600 之间的整数。')
      return
    }
    if (!Number.isInteger(warningPct) || warningPct < 1 || warningPct > 99) {
      setFormError('预警阈值必须为 1 至 99 之间的整数。')
      return
    }
    setFormError('')
    publication.begin({ name, priority, calendarId, responseMinutes, resolutionMinutes, warningPct,
      baseRevision: previous?.revision ?? 0 })
  }

  return <RevisionDialog title={original ? '发布策略新版本' : '新建 SLA 策略'}
    confirmation={publication.confirmation ? '确认发布策略版本' : undefined} close={close}
    pending={publication.pending} back={publication.back} confirm={publication.confirm} error={publication.error}
    reload={publication.conflict ? refresh : undefined}
    preview={publication.confirmation && <div className="sla-policy-confirm">
      <p>将启用 {publication.confirmation.name} 的版本 {publication.confirmation.baseRevision + 1}，适用于 {priority}。</p>
      <p className="cc-muted">已有工单保留其固定的 SLA 策略版本。</p>
    </div>}>
    <div className="sla-editor">
      <div className="cc-field"><label htmlFor="sla-policy-priority">适用优先级</label>
        <select id="sla-policy-priority" value={priority} disabled={Boolean(original)}
          onChange={event => { setPriority(event.target.value as Priority); setFormError('') }}>
          {(original ? [original.priority] : available).map(value => <option key={value} value={value}>{value} {priorities[value]}</option>)}
        </select>
      </div>
      {!original && lookup.isPending && <Loading>正在核对现有版本…</Loading>}
      <RequestError error={lookup.error} retry={() => void lookup.refetch()} />
      <RequestError error={calendars.error} retry={() => void calendars.refetch()} />
      <form className="cc-form ticket-modal-form" onSubmit={preview} key={priority + ':' + (previous?.id ?? '')}>
        <div className="cc-field"><label htmlFor="sla-policy-name">策略名称</label>
          <Input id="sla-policy-name" name="name" defaultValue={previous?.name ?? ''} required maxLength={100} /></div>
        <div className="cc-field"><label htmlFor="sla-policy-calendar">工作日历版本</label>
          <select id="sla-policy-calendar" name="calendarId" defaultValue={selectedCalendar ?? ''} required>
            <option value="">选择版本</option>
            {selectedCalendar && !items.some(item => item.id === selectedCalendar) &&
              <option value={selectedCalendar}>当前关联版本</option>}
            {items.map(calendar => <option key={calendar.id} value={calendar.id}>
              {calendar.key} · 版本 {calendar.revision} · {calendar.zoneId}
            </option>)}
          </select>
          {calendars.isPending && <Loading>正在加载日历…</Loading>}
          {calendars.hasNextPage && <Button onClick={() => void calendars.fetchNextPage()}
            loading={calendars.isFetchingNextPage}>加载更多日历版本</Button>}
          {!items.length && !calendars.isPending && !calendars.error &&
            <small>请先<Link to={tenantRoute(id) + '/admin/calendars'}>发布工作日历</Link>。</small>}
        </div>
        <div className="ticket-form-pair">
          <div className="cc-field"><label htmlFor="sla-policy-response">首次响应预算（分钟）</label>
            <Input id="sla-policy-response" name="responseMinutes" type="number" min={1} max={525_600} step={1}
              defaultValue={previous?.responseMinutes} required /></div>
          <div className="cc-field"><label htmlFor="sla-policy-resolution">解决预算（分钟）</label>
            <Input id="sla-policy-resolution" name="resolutionMinutes" type="number" min={1} max={525_600} step={1}
              defaultValue={previous?.resolutionMinutes} required /></div>
        </div>
        <div className="cc-field"><label htmlFor="sla-policy-warning">预警阈值（%）</label>
          <Input id="sla-policy-warning" name="warningPct" type="number" min={1} max={99} step={1}
            defaultValue={previous?.warningPct ?? 80} required /></div>
        <ValidationFeedback message={formError} />
        <div className="cc-actions ticket-modal-actions">
          <Button onClick={close}>取消</Button>
          <Button type="primary" htmlType="submit"
            disabled={calendars.isPending || calendars.isError || (!original && (lookup.isPending || lookup.isError))}>发布策略版本</Button>
        </div>
      </form>
    </div>
  </RevisionDialog>
}

function RetireDialog({ policy, close, refresh, onRetired }: {
  policy: Policy; close: () => void; refresh: () => Promise<void>; onRetired: (policy: Policy) => void;
}) {
  const { id } = useOrganization()
  const publication = useRevisionPublication<Policy, RetirePolicy>(policyApi(id), onRetired,
    { priority: policy.priority, baseRevision: policy.revision, active: false })
  const title = '确认停用 SLA 策略'
  return <RevisionDialog title={title} confirmation={title} close={close} back={close} confirm={publication.confirm}
    pending={publication.pending} error={publication.error} reload={publication.conflict ? refresh : undefined}
    backLabel="返回" confirmLabel="确认停用" danger preview={<>
      <p>将停用 {policy.priority} 的「{policy.name}」版本 {policy.revision}。</p>
      <p className="cc-muted">已固定此版本的工单继续按原配置计时。</p>
    </>} />
}
