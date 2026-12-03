import { Alert, Button, Input, Modal } from 'antd'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router'
import { read, tenantKey, tenantPath, usePaged, writeResponse } from '../../shared/api/workspace'
import { Loading, PageHeading, RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { TicketSlaPanel } from '../sla/TicketSlaPanel'
import { TicketAttachments } from '../attachments/TicketAttachments'
import { waitingReasons } from '../sla/slaApi'
import { DateTime, PagedContent, ReloadCommand, TicketPriority, TicketStatus } from './TicketUi'
import { actionNames, categoryRoot, isVersionConflict, priorities, readTicket, statuses, ticketRoot,
  ticketRoute, ticketUrl, useCommandKeys, useTicketMutation } from './ticketApi'
import type { Action, Actions, Assignee, Assignment, Category, Comment, HistoryEntry, Ticket, VersionedTicket } from './ticketApi'

type Command = { action: Action; reason?: string; value?: string; priority?: string }

export function TicketDetailPage() {
  const { id, access } = useOrganization()
  const ticketId = useParams().ticketId ?? ''
  const client = useQueryClient()
  const key = [...ticketRoot(id), 'detail', ticketId, access.permissionCodes] as const
  const detail = useQuery({ queryKey: key, queryFn: ({ signal }) => readTicket(id, ticketId, signal) })
  const options = useQuery({
    queryKey: [...key, 'actions', detail.data?.data.version], enabled: detail.isSuccess,
    queryFn: ({ signal }) => read<Actions>(ticketUrl(id, ticketId) + '/actions', signal),
  })
  if (detail.isError) return <RequestError error={detail.error} retry={() => void detail.refetch()} />
  if (!detail.data) return <Loading>正在加载工单…</Loading>
  return <TicketWorkspace key={ticketId} ticket={detail.data} actions={options.data}
    actionsLoading={options.isPending} actionsError={options.error}
    refresh={() => client.invalidateQueries({ queryKey: ticketRoot(id) })}
    refreshActions={() => void options.refetch()} />
}

function TicketWorkspace({ ticket, actions, actionsLoading, actionsError, refresh, refreshActions }: {
  ticket: VersionedTicket; actions?: Actions; actionsLoading: boolean; actionsError: unknown;
  refresh: () => Promise<void>; refreshActions: () => void;
}) {
  const { id, can, access } = useOrganization()
  const location = useLocation()
  const navigate = useNavigate()
  const [initialNotice, setInitialNotice] = useState(() => typeof location.state?.notice === 'string'
    ? { message: location.state.notice as string, version: ticket.data.version } : undefined)
  const [notice, setNotice] = useState('')
  const [operation, setOperation] = useState<Action | null>(null)
  const [refreshing, setRefreshing] = useState(false)
  const ticketId = ticket.data.id
  const path = ticketUrl(id, ticketId)
  const keys = [...ticketRoot(id), 'collaboration', ticketId, access.permissionCodes]
  const comments = usePaged<Comment>([...keys, 'comments'], path + '/comments')
  const history = usePaged<HistoryEntry>([...keys, 'history'], path + '/history')
  const assignments = usePaged<Assignment>([...keys, 'assignments'], path + '/assignments')
  useEffect(() => {
    if (typeof location.state?.notice === 'string') {
      void navigate(location.pathname + location.search + location.hash, { replace: true, state: null })
    }
  }, [location, navigate])
  const commandKey = useCommandKeys()
  const mutation = useTicketMutation(async ({ action, reason, value, priority }: Command) => {
    const body = reason ? { reason } : {}
    if (action === 'TRIAGE') {
      return writeResponse<Ticket>('patch', path + '/triage', { ...body, priority, ...(value ? { categoryId: value } : {}) },
        { etag: ticket.etag })
    }
    const key = commandKey([ticket.etag, action, reason, value])
    if (action === 'ASSIGN' || action === 'TRANSFER') {
      return writeResponse<Ticket>('post', path + '/assignments', { ...body, assigneeMembershipId: value }, { key, etag: ticket.etag })
    }
    return writeResponse<Ticket>('post', path + '/transitions', { ...body, action,
      ...(action === 'WAIT' ? { waitingReason: value } : {}) }, { key, etag: ticket.etag })
  })
  const versionConflict = isVersionConflict(mutation.error)
  const currentOptions = !actionsError && actions?.version === ticket.data.version ? actions : undefined
  const transfer = Boolean(ticket.data.assigneeMembershipId)
  const pageTitle = ticket.data.title || '未命名工单'
  const returnTo = can('ticket.read.tenant') ? 'queue' : can('ticket.read.assigned') && ticket.data.assigneeMembershipId === access.membershipId
    ? 'assigned' : 'mine'
  const modalActionAllowed = operation === 'ASSIGN' || operation === 'TRANSFER' ? currentOptions?.assignable
    : operation === 'TRIAGE' ? currentOptions?.canTriage : operation && currentOptions?.allowedActions.includes(operation)

  async function refreshAndClear() {
    setRefreshing(true)
    setOperation(null)
    await refresh()
    mutation.reset()
    setRefreshing(false)
  }

  function handle(command: Command) {
    setInitialNotice(undefined)
    setNotice('')
    mutation.run(command, () => {
      setOperation(null)
      setNotice(actionNames[command.action] + '成功。')
      setRefreshing(true)
      void refresh().finally(() => setRefreshing(false))
    })
  }

  function choose(action: Action) {
    mutation.reset()
    if (action === 'START' || action === 'RESUME') handle({ action })
    else setOperation(action)
  }

  return <div className="ticket-page">
    <header className="ticket-page-header">
      <Link className="ticket-back" to={ticketRoute(id, returnTo)}>返回工单列表</Link>
      <code className="ticket-number">{ticket.data.number ?? (ticket.data.status === 'DRAFT' ? '未编号草稿' : '未编号')}</code>
      <PageHeading title={pageTitle}><TicketStatus status={ticket.data.status} /></PageHeading>
    </header>
    {(notice || initialNotice?.version === ticket.data.version) &&
      <Alert type="success" showIcon title={notice || initialNotice?.message} />}
    <div className="ticket-detail-layout">
      <section className="cc-surface cc-panel ticket-description" aria-labelledby="ticket-description-title">
        <h2 id="ticket-description-title">详细描述</h2>
        <p className="ticket-text">{ticket.data.description || '尚未填写详细描述。'}</p>
      </section>
      <aside className="cc-surface cc-panel ticket-properties" aria-labelledby="ticket-properties-title">
        <h2 id="ticket-properties-title">工单属性</h2>
        <dl>
          <div><dt>优先级</dt><dd><TicketPriority priority={ticket.data.priority} /></dd></div>
          <div><dt>分类</dt><dd>{actions?.categoryName ?? ticket.data.categoryName ?? (ticket.data.categoryId ? '已分类' : '未分类')}</dd></div>
          <div><dt>请求者</dt><dd>{actions?.requesterDisplayName ?? ticket.data.requesterDisplayName ?? '组织成员'}</dd></div>
          <div><dt>处理人员</dt><dd>{actions?.assigneeDisplayName ?? ticket.data.assigneeDisplayName
            ?? (ticket.data.assigneeMembershipId ? '已分派' : '未分派')}</dd></div>
          <div><dt>创建时间</dt><dd><DateTime value={ticket.data.createdAt} /></dd></div>
          <div><dt>更新时间</dt><dd><DateTime value={ticket.data.updatedAt} /></dd></div>
          {ticket.data.waitingReason && <div><dt>等待原因</dt><dd>{waitingReasons[ticket.data.waitingReason]}</dd></div>}
        </dl>
        <div className="ticket-operations">
          <h3>可用操作</h3>
          {(actionsLoading || refreshing || (!actionsError && !currentOptions)) && <Loading>正在核对工单操作…</Loading>}
          {actions && !currentOptions && !refreshing && !actionsError &&
            <ReloadCommand refresh={() => void refreshAndClear()} />}
          <RequestError error={actionsError} retry={refreshActions} />
          {!operation && <RequestError error={mutation.error} />}
          {!operation && versionConflict && <ReloadCommand refresh={() => void refreshAndClear()} />}
          {currentOptions && !refreshing && <div className="cc-actions">
            {currentOptions.canEditDraft && <Link className="ticket-inline-action" to={ticketRoute(id, ticketId) + '/edit'}>编辑草稿</Link>}
            {currentOptions.allowedActions.filter(action => action !== 'ASSIGN' && action !== 'TRANSFER').map(action =>
              action === 'SUBMIT' ? <Link key={action} className="ticket-inline-action" to={ticketRoute(id, ticketId) + '/edit'}>正式提交</Link>
                : <Button key={action} type={action === 'CANCEL' ? 'default' : 'primary'} danger={action === 'CANCEL'}
                  onClick={() => choose(action)} disabled={mutation.isPending || versionConflict}>{actionNames[action]}</Button>)}
            {currentOptions.assignable && <Button type="primary" onClick={() => choose(transfer ? 'TRANSFER' : 'ASSIGN')}
              disabled={mutation.isPending || versionConflict}>{transfer ? '转交工单' : '分派工单'}</Button>}
            {currentOptions.canTriage && <Button onClick={() => choose('TRIAGE')}
              disabled={mutation.isPending || versionConflict}>调整分类与优先级</Button>}
            {!currentOptions.canEditDraft && !currentOptions.assignable && !currentOptions.canTriage && !currentOptions.allowedActions.length &&
              <p className="cc-muted">当前没有可执行的工单操作。</p>}
          </div>}
        </div>
      </aside>
      <div className="ticket-collaboration">
        {can('sla.read') && (ticket.data.status === 'DRAFT'
          ? <section className="cc-surface cc-panel"><h2>工单时效</h2><p className="cc-muted">尚未开始。正式提交后开始计时。</p></section>
          : <TicketSlaPanel ticketId={ticketId} />)}
        <section className="cc-surface cc-panel" aria-labelledby="ticket-comments-title">
          <div className="cc-panel-title"><h2 id="ticket-comments-title">评论与回复</h2></div>
          <PagedContent query={comments} empty="暂无评论。">{items => <ul className="ticket-comment-list">
            {items.map(item => <li key={item.id}>
              <div className="ticket-comment-header">
                <strong>{item.authorDisplayName}</strong>
                <span className="ticket-badge ticket-comment-type" data-value={item.visibility}>
                  {item.visibility === 'INTERNAL' ? '内部备注' : '公开回复'}
                </span>
                <DateTime value={item.createdAt} />
              </div>
              <p className="ticket-text">{item.body}</p>
            </li>)}
          </ul>}</PagedContent>
          {currentOptions && (currentOptions.canCommentPublic || currentOptions.canCommentInternal) &&
            <CommentForm key={String(currentOptions.canCommentPublic) + String(currentOptions.canCommentInternal)}
              path={path} actions={currentOptions} refresh={() => void refresh()} />}
        </section>
        {can('ticket.attachment.read') && <TicketAttachments ticketId={ticketId}
          canUploadPublic={Boolean(currentOptions?.canUploadPublic)}
          canUploadInternal={Boolean(currentOptions?.canUploadInternal)} />}
        <section className="cc-surface cc-panel" aria-labelledby="ticket-history-title">
          <h2 id="ticket-history-title">处理记录</h2>
          <PagedContent query={history} empty="暂无状态或分类变更。">{items => <ol className="ticket-timeline">
            {items.map(entry => <li key={entry.id}>
              <div className="ticket-record-header"><strong>{actionNames[entry.action] ?? (entry.kind === 'TRIAGE' ? '调整分类与优先级' : entry.action)}</strong>
                <DateTime value={entry.occurredAt} /></div>
              <p className="cc-muted">{[entry.actorDisplayName, entry.cycleNo ? '第 ' + entry.cycleNo + ' 轮' : null,
                entry.fromStatus && entry.toStatus && entry.fromStatus !== entry.toStatus
                  ? statuses[entry.fromStatus] + ' → ' + statuses[entry.toStatus] : null,
                entry.oldPriority && entry.newPriority && entry.oldPriority !== entry.newPriority
                  ? entry.oldPriority + ' → ' + entry.newPriority : null,
                entry.kind === 'TRIAGE' && entry.oldCategoryId !== entry.newCategoryId ? '分类已调整' : null].filter(Boolean).join(' · ')}</p>
              {entry.reason && <p className="ticket-text">{entry.reason}</p>}
            </li>)}
          </ol>}</PagedContent>
        </section>
        <section className="cc-surface cc-panel" aria-labelledby="ticket-assignments-title">
          <h2 id="ticket-assignments-title">分派历史</h2>
          <PagedContent query={assignments} empty="此工单尚未分派。">{items => <ol className="ticket-timeline">
            {items.map(entry => <li key={entry.id}>
              <div className="ticket-record-header"><strong>{entry.assigneeDisplayName}</strong>
                <DateTime value={entry.startedAt} /></div>
              <p className="cc-muted">{entry.actorDisplayName ? entry.actorDisplayName + ' 分派' : '已分派'}
                {entry.endedAt && <> · 截至 <DateTime value={entry.endedAt} /></>}</p>
              {entry.reason && <p className="ticket-text">{entry.reason}</p>}
            </li>)}
          </ol>}</PagedContent>
        </section>
      </div>
    </div>
    {operation && <OperationDialog key={operation} action={operation} ticket={ticket.data}
      allowed={Boolean(modalActionAllowed)} close={() => { if (!mutation.isPending) { setOperation(null); mutation.reset() } }}
      pending={mutation.isPending} error={mutation.error} submit={handle} reload={() => void refreshAndClear()} />}
  </div>
}

function OperationDialog({ action, ticket, allowed, close, pending, error, submit, reload }: {
  action: Action; ticket: Ticket; allowed: boolean; close: () => void; pending: boolean;
  error: unknown; submit: (command: Command) => void; reload: () => void;
}) {
  const { id, access } = useOrganization()
  const isAssignment = action === 'ASSIGN' || action === 'TRANSFER'
  const isTriage = action === 'TRIAGE'
  const requiringReason = action === 'RESOLVE' || action === 'TRANSFER' || action === 'CANCEL'
    || isTriage || action === 'WAIT' || action === 'REOPEN'
  const showReason = requiringReason || action === 'ASSIGN'
  const assignees = usePaged<Assignee>([...tenantKey(id), 'assignees', access.permissionCodes],
    tenantPath(id) + '/assignees', isAssignment && allowed)
  const eligible = assignees.data?.pages.flatMap(page => page.data).filter(person =>
    person.membershipId !== ticket.requesterMembershipId && person.membershipId !== ticket.assigneeMembershipId) ?? []
  const categories = usePaged<Category>([...categoryRoot(id), 'active'], tenantPath(id) + '/categories', isTriage && allowed)
  const conflict = isVersionConflict(error)
  const [fieldError, setFieldError] = useState('')
  const submitLabel = action === 'ASSIGN' ? '确认分派' : action === 'TRANSFER' ? '确认转交'
    : action === 'CLOSE' ? '确认关闭' : action === 'CANCEL' ? '确认取消工单'
      : action === 'WAIT' ? '确认等待' : action === 'REOPEN' ? '确认重开' : actionNames[action]
  const reasonLabel = action === 'RESOLVE' ? '处理结果' : action === 'TRANSFER' ? '转交理由'
    : action === 'ASSIGN' ? '分派理由（可选）' : '理由'

  function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!allowed || pending || conflict) return
    const input = new FormData(event.currentTarget)
    const reason = String(input.get('reason') ?? '').trim()
    if (requiringReason && !reason) { setFieldError('请填写' + reasonLabel + '。'); return }
    setFieldError('')
    submit({ action, reason, value: String(input.get('value') ?? ''), priority: String(input.get('priority') ?? '') })
  }

  return <Modal open title={actionNames[action]} footer={null} onCancel={close} closable={!pending}
    keyboard={!pending} mask={{ closable: !pending }}>
    <form className="cc-form ticket-modal-form" onSubmit={send}>
      {action === 'CLOSE' && <p className="cc-muted">确认处理结果并关闭此工单。</p>}
      {action === 'REOPEN' && <p className="cc-muted">重开后将重新进入分派队列，并开始新的解决周期。此前的处理记录和时效结果仍可查阅。</p>}
      {isAssignment && <div className="cc-field">
        <label htmlFor="ticket-assignee">处理人员</label>
        <select id="ticket-assignee" name="value" required defaultValue="" disabled={pending}>
          <option value="">选择处理人员</option>
          {eligible.map(person => <option key={person.membershipId} value={person.membershipId}>{person.displayName}</option>)}
        </select>
        {assignees.isPending && <Loading>正在加载处理人员…</Loading>}
        {!assignees.isPending && !eligible.length && !assignees.error && <p className="cc-muted">当前列表没有可选处理人员。</p>}
        <RequestError error={assignees.error} retry={() => void assignees.refetch()} />
        {assignees.hasNextPage && <Button onClick={() => void assignees.fetchNextPage()}
          loading={assignees.isFetchingNextPage}>加载更多处理人员</Button>}
      </div>}
      {isTriage && <div className="ticket-form-pair">
        <div className="cc-field"><label htmlFor="ticket-triage-category">分类</label>
          <select id="ticket-triage-category" name="value" defaultValue="">
            <option value="">保留当前分类</option>
            {categories.data?.pages.flatMap(page => page.data).map(category => <option key={category.id} value={category.id}>{category.name}</option>)}
          </select></div>
        <div className="cc-field"><label htmlFor="ticket-triage-priority">优先级</label>
          <select id="ticket-triage-priority" name="priority" defaultValue={ticket.priority}>
            {Object.entries(priorities).map(([value, label]) => <option key={value} value={value}>{value} {label}</option>)}
          </select></div>
        <RequestError error={categories.error} retry={() => void categories.refetch()} />
        {categories.hasNextPage && <Button onClick={() => void categories.fetchNextPage()}
          loading={categories.isFetchingNextPage}>加载更多分类</Button>}
      </div>}
      {action === 'WAIT' && <div className="cc-field"><label htmlFor="ticket-wait-category">等待原因</label>
        <select id="ticket-wait-category" name="value" defaultValue="WAITING_REQUESTER" aria-describedby="ticket-wait-help">
          {Object.entries(waitingReasons).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
        </select>
        <small id="ticket-wait-help">等待请求者反馈时暂停解决时效。等待外部协作时继续计时。</small>
      </div>}
      {showReason && <div className="cc-field">
        <label htmlFor="ticket-command-reason">{reasonLabel}</label>
        <Input.TextArea id="ticket-command-reason" name="reason" maxLength={500} rows={4} required={requiringReason} disabled={pending} />
      </div>}
      {fieldError && <Alert type="error" showIcon title={fieldError} />}
      {!allowed && <Alert type="warning" showIcon title="此操作当前不可用，请刷新工单。" />}
      <RequestError error={error} />
      {(conflict || !allowed) && <ReloadCommand refresh={reload} />}
      <div className="cc-actions ticket-modal-actions">
        <Button onClick={close} disabled={pending}>返回</Button>
        <Button type="primary" danger={action === 'CANCEL'} htmlType="submit" loading={pending}
          disabled={!allowed || pending || conflict || (isAssignment && !eligible.length)}>{submitLabel}</Button>
      </div>
    </form>
  </Modal>
}

function CommentForm({ path, actions, refresh }: { path: string; actions: Actions; refresh: () => void }) {
  const [body, setBody] = useState('')
  const [visibility, setVisibility] = useState<Comment['visibility']>(actions.canCommentPublic ? 'PUBLIC' : 'INTERNAL')
  const [sequence, setSequence] = useState(0)
  const [feedback, setFeedback] = useState('')
  const commandKey = useCommandKeys()
  const post = useTicketMutation((input: Pick<Comment, 'body' | 'visibility'>) =>
    writeResponse<Comment>('post', path + '/comments', input, { key: commandKey([sequence, input]) }))
  function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (post.isPending) return
    const text = body.trim()
    if (!text) { setFeedback('请填写回复内容。'); return }
    setFeedback('')
    post.run({ body: text, visibility }, () => {
      setSequence(value => value + 1)
      setBody('')
      setFeedback(visibility === 'INTERNAL' ? '内部备注已发布。' : '公开回复已发布。')
      refresh()
    })
  }
  return <form className="cc-form ticket-comment-form" onSubmit={send} aria-label="添加回复">
    <div className="cc-field"><label htmlFor="ticket-reply-body">回复内容</label>
      <Input.TextArea id="ticket-reply-body" value={body} onChange={event => setBody(event.target.value)}
        disabled={post.isPending} rows={3} maxLength={3000} /></div>
    <div className="cc-field"><label htmlFor="ticket-reply-visibility">可见范围</label>
      <select id="ticket-reply-visibility" value={visibility} disabled={post.isPending}
        onChange={event => setVisibility(event.target.value as Comment['visibility'])}>
        {actions.canCommentPublic && <option value="PUBLIC">公开回复</option>}
        {actions.canCommentInternal && <option value="INTERNAL">内部备注</option>}
      </select></div>
    <RequestError error={post.error} />
    {feedback && <p role="status" className="cc-muted">{feedback}</p>}
    <Button type="primary" htmlType="submit" loading={post.isPending} disabled={post.isPending}>发布回复</Button>
  </form>
}
