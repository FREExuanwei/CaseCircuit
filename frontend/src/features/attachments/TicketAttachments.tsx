import { Alert, Button, Modal } from 'antd'
import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import type { DragEvent, FormEvent } from 'react'
import { ApiError } from '../../shared/api/client'
import { readBlob, usePaged, write, writeResponse } from '../../shared/api/workspace'
import { RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { DateTime, PagedContent } from '../tickets/TicketUi'
import { hasUnconfirmedOutcome, ticketRoot, ticketUrl, useTicketMutation } from '../tickets/ticketApi'
import './attachments.css'

const limits = { byteSize: 10 * 1024 * 1024 }
const states = {
  RESERVED: { name: '正在接收', note: '正在保存文件。' },
  QUARANTINED: { name: '待扫描', note: '通过扫描后可下载。' },
  SCANNING: { name: '扫描中', note: '通过扫描后可下载。' },
  AVAILABLE: { name: '可下载', note: '' },
  REJECTED: { name: '未通过扫描', note: '文件已隔离，无法下载。' },
  EXPIRED: { name: '已过期', note: '文件不再可用。' },
  SCAN_UNAVAILABLE: { name: '扫描不可用', note: '文件继续隔离，可稍后刷新查看状态。' },
} as const

type Visibility = 'PUBLIC' | 'INTERNAL'
type Attachment = {
  id: string; displayName: string; contentType: string; byteSize: number; visibility: Visibility;
  status: keyof typeof states; createdAt: string; scannedAt?: string | null; canRemove: boolean;
}

function fileSize(size: number) {
  if (size < 1024) return size + ' B'
  if (size < 1024 ** 2) return (size / 1024).toFixed(1) + ' KiB'
  return (size / 1024 ** 2).toFixed(1) + ' MiB'
}

function needsScan(items: Attachment[]) {
  return items.some(item => item.status === 'RESERVED' || item.status === 'QUARANTINED' || item.status === 'SCANNING')
    ? 3_000 : false
}

export function TicketAttachments({ ticketId, canUploadPublic, canUploadInternal }: {
  ticketId: string; canUploadPublic: boolean; canUploadInternal: boolean;
}) {
  const { id, access } = useOrganization()
  const client = useQueryClient()
  const path = ticketUrl(id, ticketId) + '/attachments'
  const key = [...ticketRoot(id), 'attachments', ticketId, access.membershipId, access.permissionCodes]
  const list = usePaged<Attachment>(key, path, true, 20, {}, needsScan)
  const disabled = list.error instanceof ApiError && list.error.code === 'ATTACHMENTS_DISABLED'
  const [outcome, setOutcome] = useState('')
  const [selected, setSelected] = useState<Attachment | null>(null)
  const remove = useTicketMutation((attachmentId: string) => write<void>('delete', path + '/' + encodeURIComponent(attachmentId)))

  function refresh() {
    void client.invalidateQueries({ queryKey: key })
  }

  return <section id="ticket-attachments" className="cc-surface cc-panel" aria-labelledby="ticket-attachments-heading">
    <div className="cc-panel-title">
      <h2 id="ticket-attachments-heading">工单附件</h2>
      {!disabled && <Button size="small" onClick={refresh} disabled={list.isFetching}>刷新附件</Button>}
    </div>
    {disabled ? <Alert showIcon type="info" title="附件功能暂不可用"
      description="当前环境未启用附件上传和下载。" /> : <>
    {outcome && <Alert showIcon type="success" title={outcome} />}
    <PagedContent query={list} empty="暂无附件。">{items => <ul className="attachment-list">
      {items.map(item => <AttachmentRow item={item} key={item.id} path={path}
        onRemove={() => { remove.reset(); setSelected(item) }} />)}
    </ul>}</PagedContent>
    {list.isSuccess && (canUploadPublic || canUploadInternal) && <UploadAttachment path={path} canUploadPublic={canUploadPublic}
      canUploadInternal={canUploadInternal} inspect={async () => (await list.refetch()).isSuccess} onUploaded={() => {
        setOutcome('文件已接收。扫描状态可在附件列表查看。')
        refresh()
      }} />}
    {selected && <Modal open title="移除附件" okText="确认移除" cancelText="取消"
      confirmLoading={remove.isPending} okButtonProps={{ danger: true }}
      onCancel={() => { if (!remove.isPending) setSelected(null) }}
      onOk={() => remove.run(selected.id, () => {
        setSelected(null)
        setOutcome('附件已移除。')
        refresh()
      })}>
      <p>确认从工单中移除「{selected.displayName}」？</p>
      <RequestError error={remove.error} />
    </Modal>}
    </>}
  </section>
}

function AttachmentRow({ item, path, onRemove }: { item: Attachment; path: string; onRemove: () => void }) {
  const abort = useRef<AbortController | null>(null)
  useEffect(() => () => abort.current?.abort(), [])
  const download = useTicketMutation(async () => {
    const controller = new AbortController()
    abort.current = controller
    try {
      return await readBlob(path + '/' + encodeURIComponent(item.id) + '/content', controller.signal)
    } finally { abort.current = null }
  })
  function save() {
    download.run(undefined, blob => {
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = item.displayName
      document.body.append(link)
      link.click()
      link.remove()
      window.setTimeout(() => URL.revokeObjectURL(url), 1_000)
    })
  }
  const status = states[item.status]
  return <li className="attachment-row">
    <div className="attachment-info">
      <span className="attachment-glyph" aria-hidden="true">{item.contentType.startsWith('image/') ? '图' : '文'}</span>
      <div>
        <strong>{item.displayName}</strong>
        <p className="cc-muted">{fileSize(item.byteSize)} · {item.visibility === 'INTERNAL' ? '内部可见' : '公开附件'} · <DateTime value={item.createdAt} /></p>
        {status?.note && <p className="cc-muted">{status.note}</p>}
      </div>
    </div>
    <div className="attachment-actions">
      <span className="attachment-status" data-status={item.status}>{status?.name ?? '状态未知'}</span>
      {item.status === 'AVAILABLE' && <Button size="small" onClick={save} aria-label={'下载 ' + item.displayName}
        loading={download.isPending} disabled={download.isPending}>下载</Button>}
      {item.canRemove && <Button size="small" aria-label={'移除 ' + item.displayName} onClick={onRemove}>移除</Button>}
    </div>
    <RequestError error={download.error} retry={item.status === 'AVAILABLE' ? save : undefined} />
  </li>
}

function UploadAttachment({ path, canUploadPublic, canUploadInternal, inspect, onUploaded }: {
  path: string; canUploadPublic: boolean; canUploadInternal: boolean; inspect: () => Promise<boolean>; onUploaded: () => void;
}) {
  const [file, setFile] = useState<File | null>(null)
  const [visibility, setVisibility] = useState<Visibility>(canUploadPublic ? 'PUBLIC' : 'INTERNAL')
  const [fileError, setFileError] = useState('')
  const [checking, setChecking] = useState(false)
  const [uncertain, setUncertain] = useState(false)
  const [progress, setProgress] = useState<number>()
  const [dragging, setDragging] = useState(false)
  const input = useRef<HTMLInputElement>(null)
  const abort = useRef<AbortController | null>(null)
  useEffect(() => () => abort.current?.abort(), [])
  const upload = useTicketMutation(async ({ file, visibility }: { file: File; visibility: Visibility }) => {
    const body = new FormData()
    body.append('file', file)
    body.append('visibility', visibility)
    const controller = new AbortController()
    abort.current = controller
    try {
      return await writeResponse<Attachment>('post', path, body, {
        signal: controller.signal, timeout: 120_000,
        onUploadProgress: event => {
          if (event.total && event.total > 0) setProgress(Math.min(100, Math.round(event.loaded / event.total * 100)))
        },
      })
    } catch (error) {
      if (hasUnconfirmedOutcome(error)) setUncertain(true)
      throw error
    } finally { abort.current = null }
  })

  function select(candidate: File | undefined) {
    setFileError('')
    setFile(null)
    setProgress(undefined)
    if (!candidate) return
    if (!/\.(png|jpe?g|txt)$/i.test(candidate.name)) { setFileError('请选择 PNG、JPEG 或 TXT 文件。'); return }
    if (!candidate.size) { setFileError('请选择有内容的文件。'); return }
    if (candidate.size > limits.byteSize) { setFileError('文件超过 10 MiB 的大小限制。'); return }
    setFile(candidate)
    if (!uncertain) upload.reset()
  }

  function drop(event: DragEvent) {
    event.preventDefault()
    setDragging(false)
    if (upload.isPending) return
    if (event.dataTransfer.files.length > 1) { setFileError('每次上传一个文件。'); return }
    select(event.dataTransfer.files[0])
  }

  function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!file || uncertain || upload.isPending
      || (visibility === 'PUBLIC' ? !canUploadPublic : !canUploadInternal)) return
    setProgress(undefined)
    upload.run({ file, visibility }, () => {
      setFile(null)
      setProgress(undefined)
      if (input.current) input.current.value = ''
      onUploaded()
    })
  }

  return <form className="cc-form attachment-form" onSubmit={send} aria-label="上传工单附件">
    <div className="attachment-drop cc-field" data-dragging={dragging} onDrop={drop} onDragOver={event => {
      event.preventDefault()
      if (!upload.isPending) setDragging(true)
    }} onDragLeave={() => setDragging(false)}>
      <label htmlFor="ticket-attachment-file">选择文件</label>
      <input id="ticket-attachment-file" ref={input} type="file" accept=".png,.jpg,.jpeg,.txt"
        disabled={upload.isPending} onChange={event => select(event.currentTarget.files?.[0])} />
      <small>也可拖入文件。单个文件最大 10 MiB，支持 PNG、JPEG、TXT。</small>
      {file && <p className="attachment-selected">{file.name} · {fileSize(file.size)}</p>}
    </div>
    <div className="cc-field">
      <label htmlFor="ticket-attachment-visibility">附件可见范围</label>
      <select id="ticket-attachment-visibility" value={visibility} disabled={upload.isPending}
        onChange={event => setVisibility(event.target.value as Visibility)}>
        {canUploadPublic && <option value="PUBLIC">公开附件</option>}
        {canUploadInternal && <option value="INTERNAL">内部附件</option>}
      </select>
    </div>
    {fileError && <Alert showIcon type="error" title={fileError} />}
    <RequestError error={upload.error} />
    {upload.isPending && <div className="attachment-progress">
      <progress aria-label="附件上传进度" max={100} value={progress} />
      <p role="status" className="cc-muted">{progress === 100 ? '正在等待服务确认…' : progress === undefined ? '正在上传…' : '已上传 ' + progress + '%'}</p>
    </div>}
    {uncertain && <>
      <p className="cc-muted">上传结果暂未确认。请刷新附件列表，核对文件后再决定是否重试。</p>
      <Button loading={checking} disabled={checking} onClick={() => {
        setChecking(true)
        void inspect().then(success => { if (success) setUncertain(false) }).finally(() => setChecking(false))
      }}>检查附件列表</Button>
    </>}
    <Button type="primary" htmlType="submit" aria-label="上传附件" loading={upload.isPending}
      disabled={!file || uncertain || upload.isPending}>上传附件</Button>
  </form>
}
