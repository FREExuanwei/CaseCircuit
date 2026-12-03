import { Alert, Button, Modal } from 'antd'
import { useState } from 'react'
import type { ReactNode } from 'react'
import { ApiError } from '../../shared/api/client'
import { write } from '../../shared/api/workspace'
import { RequestError } from '../../shared/api/workspaceUi'
import { useCommandKeys, useTicketMutation } from '../tickets/ticketApi'
import './sla.css'

export function useRevisionPublication<T, V>(path: string, onPublished: (value: T, input: V) => void, initial?: V) {
  const key = useCommandKeys()
  const [confirmation, setConfirmation] = useState<V | null>(initial ?? null)
  const mutation = useTicketMutation((input: V) => write<T>('post', path, input, key(input)))
  const conflict = mutation.error instanceof ApiError && mutation.error.code === 'REVISION_CONFLICT'
  return {
    confirmation,
    pending: mutation.isPending,
    conflict,
    error: mutation.error,
    begin: setConfirmation,
    back: () => {
      setConfirmation(null)
      mutation.reset()
    },
    confirm: () => {
      if (confirmation !== null && !conflict) mutation.run(confirmation, value => onPublished(value, confirmation))
    },
  }
}

export function RevisionDialog({ title, confirmation, close, children, preview, pending, back, confirm, error, reload,
  confirmLabel = '确认发布', backLabel = '返回编辑', danger = false }: {
  title: string; confirmation?: string; close: () => void; children?: ReactNode; preview?: ReactNode;
  pending: boolean; back: () => void; confirm: () => void; error: unknown; reload?: () => Promise<void>;
  confirmLabel?: string; backLabel?: string; danger?: boolean;
}) {
  const [reloading, setReloading] = useState(false)
  const busy = pending || reloading
  return <Modal open title={confirmation ?? title} width={confirmation ? 530 : 710} footer={null}
    onCancel={() => { if (!busy) close() }} keyboard={!busy} closable={!busy} mask={{ closable: !busy }}>
    {children && <div hidden={Boolean(confirmation)}>{children}</div>}
    {confirmation && <div className="sla-confirm">
      {preview}
      <RequestError error={error} />
      {reload && <Button disabled={busy} onClick={() => {
        setReloading(true)
        void reload().finally(() => setReloading(false))
      }}>加载最新版本</Button>}
      <div className="cc-actions ticket-modal-actions">
        <Button disabled={busy} onClick={back}>{backLabel}</Button>
        <Button type="primary" danger={danger} loading={busy} disabled={busy || Boolean(reload)}
          onClick={confirm}>{confirmLabel}</Button>
      </div>
    </div>}
  </Modal>
}

export function ValidationFeedback({ message }: { message: string }) {
  return message && <Alert type="error" showIcon title={message} />
}
