import { Button, Modal } from 'antd'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { Suspense, useEffect, useState } from 'react'
import { Link, Navigate, Outlet, useLocation, useNavigate } from 'react-router'
import { AntWorkspaceTheme } from '../../app/AntWorkspaceTheme'
import { expiredEvent, write } from '../../shared/api/workspace'
import { Loading, RequestError } from '../../shared/api/workspaceUi'
import { useClearWorkspace, useSession } from './session'

export function RequireSession() {
  const session = useSession()
  const client = useQueryClient()
  const [verifiedUser, setVerifiedUser] = useState<string>()
  const clear = useClearWorkspace()
  const location = useLocation()
  const observedUser = session.data?.user.id
  useEffect(() => {
    const expire = () => { void clear() }
    window.addEventListener(expiredEvent, expire)
    return () => window.removeEventListener(expiredEvent, expire)
  }, [clear])
  useEffect(() => {
    if (!session.isFetchedAfterMount || !observedUser || verifiedUser === observedUser) return
    let current = true
    const business = { predicate: (query: { queryKey: readonly unknown[] }) =>
      query.queryKey[0] === 'workspace' && query.queryKey[1] !== 'session' }
    void client.cancelQueries(business).then(() => {
      if (!current) return
      client.removeQueries(business)
      setVerifiedUser(observedUser)
    })
    return () => { current = false }
  }, [client, observedUser, session.isFetchedAfterMount, verifiedUser])

  if (session.isPending || !session.isFetchedAfterMount) return <Loading>正在验证会话…</Loading>
  if (session.isError) return <RequestError error={session.error} retry={() => void session.refetch()} />
  if (!session.data) return <Navigate to="/login" replace state={{ from: location.pathname + location.search + location.hash, expired: Boolean(verifiedUser) }} />
  if (observedUser !== verifiedUser) return <Loading>正在验证会话…</Loading>
  return <AntWorkspaceTheme>
    <WorkspaceNav name={session.data.user.displayName} admin={session.data.platformAdmin} />
    <Suspense fallback={<Loading>正在加载工作区…</Loading>}><Outlet /></Suspense>
  </AntWorkspaceTheme>
}

function WorkspaceNav({ name, admin }: { name: string; admin: boolean }) {
  const clear = useClearWorkspace()
  const navigate = useNavigate()
  const [confirm, setConfirm] = useState(false)
  const logout = useMutation({ mutationFn: () => write<void>('post', '/auth/logout'), onSuccess: async () => {
    await clear()
    navigate('/login', { replace: true })
  } })
  const location = useLocation()
  const activeTenant = /^\/t\/([^/]+)/.exec(location.pathname)?.[1]
  return <>
    <div className="cc-workspace-nav">
      <nav aria-label="账户与组织">
        <Link to="/organizations">我的组织</Link>
        <Link to="/account" state={{ tenantId: activeTenant }}>账户设置</Link>
        {admin && <Link to="/platform/users">平台治理</Link>}
      </nav>
      <div className="cc-actions"><span>{name}</span>
        <Button onClick={() => { logout.reset(); setConfirm(true) }}>退出登录</Button>
      </div>
    </div>
    <Modal open={confirm} title="退出当前会话？" okText="退出登录" cancelText="取消"
      confirmLoading={logout.isPending} onOk={() => logout.mutate()} onCancel={() => setConfirm(false)}>
      <RequestError error={logout.error} />
    </Modal>
  </>
}
