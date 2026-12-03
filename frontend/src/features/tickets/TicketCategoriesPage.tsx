import { Alert, Button, Input, Modal } from 'antd'
import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { tenantPath, usePaged, write } from '../../shared/api/workspace'
import { PageHeading, RequestError, StatusTag } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { PagedContent, TicketAccessDenied } from './TicketUi'
import { categoryRoot, ticketRoot, useTicketMutation } from './ticketApi'
import type { Category } from './ticketApi'

export function TicketCategoriesPage() {
  const { can } = useOrganization()
  return can('category.manage') ? <CategoryDirectory /> : <TicketAccessDenied />
}

function CategoryDirectory() {
  const { id } = useOrganization()
  const client = useQueryClient()
  const path = tenantPath(id) + '/categories'
  const categories = usePaged<Category>([...categoryRoot(id), 'all'], path, true, 20, { includeInactive: 'true' })
  const [active, setActive] = useState<Category | 'new' | null>(null)
  const [notice, setNotice] = useState('')
  function updated(message: string) {
    setActive(null)
    setNotice(message)
    void client.invalidateQueries({ queryKey: categoryRoot(id) })
    void client.invalidateQueries({ queryKey: ticketRoot(id) })
  }
  return <div className="ticket-page">
    <header className="ticket-page-header">
      <PageHeading title="工单分类"><Button type="primary" onClick={() => setActive('new')}>新建分类</Button></PageHeading>
      <p className="cc-muted">维护提交和分派时可选的分类。停用后，原有工单仍保留分类记录。</p>
    </header>
    {notice && <Alert type="success" showIcon title={notice} />}
    <section className="cc-surface cc-panel" aria-label="分类列表">
      <PagedContent query={categories} empty="暂无工单分类。">{items => <ul className="cc-directory">
        {items.map(category => <li key={category.id} className="cc-directory-row">
          <div><strong className="cc-row-title">{category.name}</strong><p><code className="ticket-number">{category.code}</code></p></div>
          <div className="cc-actions"><StatusTag status={category.active ? 'ACTIVE' : 'DISABLED'} />
            <Button onClick={() => setActive(category)} aria-label={'编辑分类 ' + category.name}>编辑</Button></div>
        </li>)}
      </ul>}</PagedContent>
    </section>
    {active && <CategoryForm path={path} category={active === 'new' ? undefined : active}
      close={() => setActive(null)} updated={updated} />}
  </div>
}

function CategoryForm({ path, category, close, updated }: {
  path: string; category?: Category; close: () => void; updated: (message: string) => void;
}) {
  const [error, setError] = useState('')
  const command = useTicketMutation((body: { name: string; code?: string; active?: boolean }) =>
    write<Category>(category ? 'patch' : 'post', path + (category ? '/' + encodeURIComponent(category.id) : ''), body))
  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (command.isPending) return
    const data = new FormData(event.currentTarget)
    const name = String(data.get('name') ?? '').trim()
    if (!name) { setError('请输入分类名称。'); return }
    const body = category ? { name, active: data.get('active') === 'enabled' }
      : { name, code: String(data.get('code') ?? '').trim().toUpperCase() }
    setError('')
    command.run(body, () => updated(category ? '工单分类已更新。' : '工单分类已创建。'))
  }
  return <Modal open title={category ? '编辑工单分类' : '新建工单分类'} onCancel={() => { if (!command.isPending) close() }} footer={null}>
    <form className="cc-form ticket-modal-form" onSubmit={save}>
      <div className="cc-field"><label htmlFor="ticket-category-name">分类名称</label>
        <Input id="ticket-category-name" name="name" defaultValue={category?.name ?? ''} required maxLength={100} /></div>
      <div className="cc-field"><label htmlFor="ticket-category-code">分类编码</label>
        <Input id="ticket-category-code" name="code" defaultValue={category?.code ?? ''} readOnly={Boolean(category)}
          required={!category} maxLength={50} pattern="[A-Za-z0-9][A-Za-z0-9_\-]{0,49}" aria-describedby="ticket-category-code-hint" />
        <small id="ticket-category-code-hint">使用英文字母、数字、下划线或连字符。</small></div>
      {category && <div className="cc-field"><label htmlFor="ticket-category-active">状态</label>
        <select id="ticket-category-active" name="active" defaultValue={category.active ? 'enabled' : 'disabled'}>
          <option value="enabled">启用</option><option value="disabled">停用</option>
        </select></div>}
      {error && <Alert type="error" showIcon title={error} />}
      <RequestError error={command.error} />
      <div className="cc-actions ticket-modal-actions">
        <Button disabled={command.isPending} onClick={close}>取消</Button>
        <Button type="primary" htmlType="submit" loading={command.isPending} disabled={command.isPending}>保存分类</Button>
      </div>
    </form>
  </Modal>
}
