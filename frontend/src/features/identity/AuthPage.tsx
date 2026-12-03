import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import type { FormEvent } from 'react'
import { Link, useLocation, useNavigate } from 'react-router'
import { read, write } from '../../shared/api/workspace'
import type { User } from '../../shared/api/workspace'
import { requestErrorInfo } from '../../shared/api/requestFeedback'
import { PasswordField } from './PasswordField'

function FailureNotice({ error, login, retry }: { error: unknown; login?: boolean; retry?: () => void }) {
  if (!error) return null
  const { message, requestId } = requestErrorInfo(error, login)
  return <div className="cc-feedback" data-tone="error" role="alert">
    <div><p>{message}</p>{requestId && <small>请求 ID {requestId}</small>}</div>
    {retry && <button type="button" className="cc-button" onClick={retry}>重试</button>}
  </div>
}

export function AuthPage({ register = false }: { register?: boolean }) {
  const client = useQueryClient()
  const navigate = useNavigate()
  const location = useLocation()
  const registration = useQuery({
    queryKey: ['registration'], queryFn: ({ signal }) => read<{ enabled: boolean }>('/auth/registration', signal),
  })
  const command = useMutation({
    gcTime: 0,
    mutationFn: (body: Record<string, FormDataEntryValue>) => write<User>('post', register ? '/auth/register' : '/auth/login', body),
    onSuccess: async () => {
      if (register) { navigate('/login', { replace: true, state: { registered: true } }); return }
      await client.cancelQueries({ queryKey: ['workspace'] })
      client.removeQueries({ queryKey: ['workspace'] })
      const from: unknown = location.state?.from
      navigate(typeof from === 'string' && /^\/(?:organizations(?=$|[/?#])|account(?=$|[/?#])|join(?=$|[/?#])|t\/|platform\/)/.test(from)
        ? from : '/organizations', { replace: true })
    },
  })

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (command.isPending) return
    command.mutate(Object.fromEntries(new FormData(event.currentTarget)))
  }

  return <section className="cc-surface cc-auth" aria-labelledby="auth-title">
    <div className="cc-auth-copy">
      <h1 id="auth-title">{register ? '创建 CaseCircuit 账户' : '登录 CaseCircuit'}</h1>
      <p>{register ? '使用工作邮箱创建账户。加入组织需要管理员邀请。' : '使用工作邮箱登录，进入所属组织的服务工作台。'}</p>
    </div>
    {register && registration.isPending && <p className="cc-inline-state" role="status">正在加载…</p>}
    {register && <FailureNotice error={registration.error} retry={() => void registration.refetch()} />}
    {register && registration.data?.enabled === false && <p className="cc-feedback" role="status">自助注册已关闭，请联系管理员开通账户。</p>}
    {(!register || registration.data?.enabled) && <form className="cc-form" onSubmit={submit}>
      {location.state?.registered && <p className="cc-feedback" data-tone="success" role="status">账户已创建，请登录。</p>}
      {location.state?.passwordChanged && <p className="cc-feedback" data-tone="success" role="status">密码已更新，请重新登录。</p>}
      {location.state?.expired && <p className="cc-feedback" data-tone="warning" role="alert">会话已失效，请重新登录。</p>}
      <FailureNotice error={command.error} login={!register} />
      <div className="cc-field"><label htmlFor="email">邮箱</label>
        <input className="cc-control" id="email" name="email" type="email" autoComplete="username" required maxLength={254} /></div>
      {register && <div className="cc-field"><label htmlFor="displayName">显示名称</label>
        <input className="cc-control" id="displayName" name="displayName" autoComplete="name" required maxLength={100} /></div>}
      <PasswordField id="password" label="密码" autoComplete={register ? 'new-password' : 'current-password'} newPassword={register} />
      <button type="submit" className="cc-button cc-button-primary" disabled={command.isPending} aria-busy={command.isPending}
        aria-label={register ? '创建账户' : '登录'}>{command.isPending ? '正在提交…' : register ? '创建账户' : '登录'}</button>
    </form>}
    {register ? <Link to="/login">返回登录</Link> : registration.data?.enabled && <Link to="/register">创建账户</Link>}
  </section>
}
