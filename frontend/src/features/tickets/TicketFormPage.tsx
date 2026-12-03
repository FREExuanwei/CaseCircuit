import { Alert, Button, Input } from 'antd'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { read, tenantPath, tenantRoute, usePaged, writeResponse } from '../../shared/api/workspace'
import { Loading, PageHeading, RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { ReloadCommand, TicketAccessDenied } from './TicketUi'
import { categoryRoot, createDraft, hasUnconfirmedOutcome, isVersionConflict, priorities, readTicket, ticketRoot,
  ticketRoute, ticketUrl, updateDraft, useCommandKeys, useTicketMutation } from './ticketApi'
import type { Actions, Category, Draft, Priority, Ticket, VersionedTicket } from './ticketApi'

type FieldErrors = Partial<Record<keyof Draft, string>>

export function TicketFormPage({ edit = false }: { edit?: boolean }) {
  const { id, can, access } = useOrganization()
  const ticketId = useParams().ticketId ?? ''
  const editable = edit && can('ticket.draft.edit')
  const key = [...ticketRoot(id), 'detail', ticketId, access.permissionCodes]
  const existing = useQuery({ queryKey: key, enabled: editable && Boolean(ticketId),
    queryFn: ({ signal }) => readTicket(id, ticketId, signal) })
  const actions = useQuery({ queryKey: [...key, 'actions'], enabled: editable && Boolean(existing.data) && !existing.isError,
    queryFn: ({ signal }) => read<Actions>(ticketUrl(id, ticketId) + '/actions', signal) })
  if (!edit) return can('ticket.create') ? <TicketForm /> : <TicketAccessDenied />
  if (!editable) return <TicketAccessDenied />
  if (existing.isError || actions.isError) return <RequestError error={existing.error || actions.error}
    retry={() => void (existing.isError ? existing.refetch() : actions.refetch())} />
  if (!existing.data || !actions.data) return <Loading>正在加载草稿…</Loading>
  if (!actions.data.canEditDraft || existing.data.data.status !== 'DRAFT') return <TicketAccessDenied />
  return <TicketForm key={ticketId} original={existing.data}
    reload={async () => (await existing.refetch()).data} />
}

function TicketForm({ original, reload }: { original?: VersionedTicket; reload?: () => Promise<VersionedTicket | undefined> }) {
  const { id, can } = useOrganization()
  const client = useQueryClient()
  const navigate = useNavigate()
  const current = useRef(original)
  const creationAttempt = useRef<Draft | null>(null)
  const [saved, setSaved] = useState(original)
  const [input, setInput] = useState<Draft>(() => fromTicket(original?.data))
  const [errors, setErrors] = useState<FieldErrors>({})
  const [reloading, setReloading] = useState(false)
  const [retrySubmit, setRetrySubmit] = useState(false)
  const categories = usePaged<Category>([...categoryRoot(id), 'active'], tenantPath(id) + '/categories', can('category.read'))
  const categoryItems = categories.data?.pages.flatMap(page => page.data) ?? []
  const categoryMissing = input.categoryId && !categoryItems.some(item => item.id === input.categoryId)
  const commandKey = useCommandKeys()
  const command = useTicketMutation(async ({ draft, submit }: { draft: Draft; submit: boolean }) => {
    if (!current.current) {
      const firstInput = creationAttempt.current ?? draft
      creationAttempt.current = firstInput
      try {
        current.current = await createDraft(id, firstInput, commandKey(['create', firstInput]))
        setSaved(current.current)
      } catch (error) {
        if (!hasUnconfirmedOutcome(error)) creationAttempt.current = null
        throw error
      }
    }
    let next = current.current
    const previous = fromTicket(next.data)
    const changes: Partial<Draft> = {}
    if (draft.title !== previous.title) changes.title = draft.title
    if (draft.description !== previous.description) changes.description = draft.description
    if (draft.categoryId !== previous.categoryId) changes.categoryId = draft.categoryId
    if (draft.priority !== previous.priority) changes.priority = draft.priority
    if (Object.keys(changes).length) {
      next = await updateDraft(id, next.data.id, changes, next.etag)
      current.current = next
      setSaved(next)
    }
    void client.invalidateQueries({ queryKey: [...ticketRoot(id), 'summary'] })
    void client.invalidateQueries({ queryKey: [...ticketRoot(id), 'list'] })
    void client.invalidateQueries({ queryKey: [...ticketRoot(id), 'recent'] })
    if (!submit) return next.data
    const body = { action: 'SUBMIT' }
    try {
      const result = await writeResponse<Ticket>('post', ticketUrl(id, next.data.id) + '/transitions', body,
        { key: commandKey(['submit', next.data.id, next.etag]), etag: next.etag })
      return result.data
    } catch (error) {
      setRetrySubmit(hasUnconfirmedOutcome(error))
      throw error
    }
  })
  const versionConflict = isVersionConflict(command.error)
  const disabled = command.isPending || reloading || versionConflict
  const lockInput = disabled || retrySubmit

  function change<K extends keyof Draft>(field: K, value: Draft[K]) {
    setInput(previous => ({ ...previous, [field]: value }))
    setErrors(previous => ({ ...previous, [field]: undefined }))
  }

  function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (disabled) return
    const submit = ((event.nativeEvent as SubmitEvent).submitter as HTMLButtonElement | null)?.value === 'submit'
    if (retrySubmit && !submit) return
    const draft = { ...input, title: input.title.trim(), description: input.description.trim() }
    const fieldErrors: FieldErrors = {}
    if (submit) {
      if (!draft.title) fieldErrors.title = '请输入工单标题。'
      if (!draft.description) fieldErrors.description = '请输入详细描述。'
      if (!draft.categoryId) fieldErrors.categoryId = '请选择分类。'
    }
    if (draft.title.length > 120) fieldErrors.title = '标题最多 120 个字符。'
    if (draft.description.length > 5000) fieldErrors.description = '详细描述最多 5,000 个字符。'
    setErrors(fieldErrors)
    const firstError = Object.keys(fieldErrors)[0]
    if (firstError) { event.currentTarget.querySelector<HTMLElement>(`[name="${firstError}"]`)?.focus(); return }
    command.run({ draft, submit }, result => {
      void client.invalidateQueries({ queryKey: ticketRoot(id) })
      navigate(ticketRoute(id, result.id), { replace: true, state: { notice: submit ? '工单已正式提交。' : '草稿已保存。' } })
    })
  }

  async function refresh() {
    if (!reload || reloading) return
    setReloading(true)
    try {
      const latest = await reload()
      if (latest) {
        current.current = latest
        setSaved(latest)
        setInput(fromTicket(latest.data))
        command.reset()
      }
    } finally { setReloading(false) }
  }

  return <div className="ticket-page">
    <header className="ticket-page-header">
      <Link className="ticket-back" to={saved ? ticketRoute(id, saved.data.id) : ticketRoute(id, 'mine')}>返回工单</Link>
      <PageHeading title={original ? '编辑草稿' : '新建工单'} />
      <p className="cc-muted">填写请求详情。正式提交后可在「我的工单」查看进度。</p>
    </header>
    <section className="cc-surface cc-panel ticket-editor">
      <form className="cc-form ticket-form" onSubmit={send} noValidate>
        <div className="cc-field"><label htmlFor="ticket-title">标题</label>
          <Input id="ticket-title" name="title" value={input.title} maxLength={120}
            placeholder="简要说明需要什么帮助" disabled={lockInput}
            aria-invalid={Boolean(errors.title)} aria-describedby={errors.title ? 'ticket-title-error' : undefined}
            onChange={event => change('title', event.target.value)} />
          {errors.title && <p className="ticket-field-error" id="ticket-title-error" role="alert">{errors.title}</p>}
        </div>
        <div className="cc-field"><label htmlFor="ticket-description">详细描述</label>
          <Input.TextArea id="ticket-description" name="description" value={input.description} maxLength={5000}
            rows={7} placeholder="说明情况、影响范围以及期望结果" disabled={lockInput}
            aria-invalid={Boolean(errors.description)} aria-describedby={errors.description ? 'ticket-description-error' : undefined}
            onChange={event => change('description', event.target.value)} />
          {errors.description && <p className="ticket-field-error" id="ticket-description-error" role="alert">{errors.description}</p>}
        </div>
        <div className="ticket-form-pair">
          <div className="cc-field"><label htmlFor="ticket-category">分类</label>
            <select id="ticket-category" name="categoryId" value={input.categoryId ?? ''} disabled={lockInput}
              aria-invalid={Boolean(errors.categoryId)} aria-describedby={errors.categoryId ? 'ticket-category-error' : undefined}
              onChange={event => change('categoryId', event.target.value || null)}>
              <option value="">选择分类</option>
              {categoryMissing && <option value={input.categoryId ?? ''}>{saved?.data.categoryName ?? '当前分类'}</option>}
              {categoryItems.map(category => <option value={category.id} key={category.id}>{category.name}</option>)}
            </select>
            {errors.categoryId && <p className="ticket-field-error" id="ticket-category-error" role="alert">{errors.categoryId}</p>}
          </div>
          <div className="cc-field"><label htmlFor="ticket-priority">优先级</label>
            <select id="ticket-priority" name="priority" value={input.priority} disabled={lockInput}
              onChange={event => change('priority', event.target.value as Priority)}>
              {Object.entries(priorities).map(([value, label]) => <option key={value} value={value}>{value} {label}</option>)}
            </select>
          </div>
        </div>
        {can('category.read') && categories.isPending && <Loading>正在加载分类…</Loading>}
        <RequestError error={categories.error} retry={() => void categories.refetch()} />
        {categories.hasNextPage && <Button onClick={() => void categories.fetchNextPage()}
          loading={categories.isFetchingNextPage}>加载更多分类</Button>}
        {categoryItems.length === 0 && !categories.isPending && !categories.isError &&
          <Alert type="info" title={can('category.manage') ? <>
            正式提交需要启用的分类。<Link to={tenantRoute(id) + '/admin/categories'}>管理分类</Link>
          </> : '正式提交需要启用的分类，请联系组织管理员。'} />}
        <RequestError error={command.error} />
        {retrySubmit && <p className="cc-muted" role="status">提交结果暂未确认。再次选择「正式提交」会重试同一次提交。</p>}
        {command.isError && saved && !original &&
          <p role="status" className="cc-muted">草稿已保存。<Link to={ticketRoute(id, saved.data.id)}>查看已保存工单</Link></p>}
        {versionConflict && (reload ? <ReloadCommand refresh={() => void refresh()} label="加载最新草稿" />
          : saved && <Link to={ticketRoute(id, saved.data.id)}>刷新工单</Link>)}
        <div className="cc-actions ticket-form-actions">
          <Button htmlType="submit" value="draft" aria-label="保存草稿" disabled={disabled || retrySubmit}
            loading={command.isPending && !command.variables?.submit}>保存草稿</Button>
          <Button type="primary" htmlType="submit" value="submit" aria-label="正式提交" disabled={disabled}
            loading={command.isPending && command.variables?.submit}>正式提交</Button>
        </div>
      </form>
    </section>
  </div>
}

function fromTicket(ticket?: Ticket): Draft {
  return { title: ticket?.title ?? '', description: ticket?.description ?? '',
    categoryId: ticket?.categoryId ?? null, priority: ticket?.priority ?? 'P3' }
}

