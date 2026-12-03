import { useState } from 'react'

export function PasswordField({ id, label, autoComplete, newPassword = false }: {
  id: string; label: string; autoComplete: string; newPassword?: boolean;
}) {
  const [shown, setShown] = useState(false)
  return <div className="cc-field">
    <label htmlFor={id}>{label}</label>
    <div className="cc-password">
      <input className="cc-control" id={id} name={id} autoComplete={autoComplete} type={shown ? 'text' : 'password'}
        required maxLength={256} minLength={newPassword ? 12 : undefined} />
      <button type="button" className="cc-button" aria-controls={id}
        aria-label={(shown ? '隐藏' : '显示') + label} onClick={() => setShown(value => !value)}>{shown ? '隐藏' : '显示'}</button>
    </div>
  </div>
}
