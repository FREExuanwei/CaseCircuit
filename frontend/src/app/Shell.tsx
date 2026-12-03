import { createContext, Suspense, useContext, useState } from 'react'
import { NavLink, Outlet, useLocation, useMatch } from 'react-router'
import { tenantRoute } from '../shared/routes'
import { useCaseCircuitTheme } from './theme'

const TenantNavigationContext = createContext<HTMLDivElement | null>(null)
const TenantToolbarContext = createContext<HTMLDivElement | null>(null)
export const useTenantNavigation = () => useContext(TenantNavigationContext)
export const useTenantToolbar = () => useContext(TenantToolbarContext)

export function Shell() {
  const { pathname } = useLocation()
  const tenantId = useMatch('/t/:tenantId/*')?.params.tenantId
  const [tenantNavigation, setTenantNavigation] = useState<HTMLDivElement | null>(null)
  const [tenantToolbar, setTenantToolbar] = useState<HTMLDivElement | null>(null)
  const titles: Record<string, string> = {
    '/': '工作台', '/health': '连接诊断', '/login': '登录', '/register': '注册',
    '/account': '个人中心', '/organizations': '我的组织', '/join': '接受邀请',
  }
  const tenantTitles: Record<string, string> = { '': '组织工作台', 'tickets/mine': '我的工单', 'tickets/new': '新建工单',
    'tickets/assigned': '待处理工单', 'tickets/queue': '工单管理', 'settings': '组织管理',
    'admin/categories': '工单分类', 'admin/roles': '角色与权限', 'admin/members': '成员管理', 'admin/audit': '审计日志',
    'admin/calendars': '工作日历', 'admin/sla': 'SLA 策略', notifications: '通知中心', analytics: '运营分析' }
  const tail = pathname.split('/').slice(3).join('/')
  const title = titles[pathname] ?? (tenantId ? tenantTitles[tail] ?? (tail.endsWith('/edit') ? '编辑草稿' : '工单详情')
    : pathname.startsWith('/platform/') ? '平台治理' : '页面不存在')
  const { mode, toggleTheme } = useCaseCircuitTheme()
  const nextTheme = mode === 'dark' ? '浅色主题' : '深色主题'

  return (
    <div className="app-shell">
      <a className="skip-link" href="#main-content">跳到主要内容</a>
      <aside className="sidebar">
        <NavLink to="/" className="brand" aria-label="CaseCircuit 首页">
          <span className="brand-symbol" aria-hidden="true"><i /><i /><i /></span>
          <span className="brand-name">CaseCircuit<span>服务请求平台</span></span>
        </NavLink>
        <nav aria-label="主导航">
          <NavLink to={tenantId ? tenantRoute(tenantId) : '/'} end><span className="nav-glyph grid-glyph" aria-hidden="true" />工作台</NavLink>
          <div className="cc-tenant-nav" ref={setTenantNavigation} />
          <NavLink to="/organizations"><span className="nav-glyph organization-glyph" aria-hidden="true" />组织访问</NavLink>
          <NavLink to="/health"><span className="nav-glyph connection-glyph" aria-hidden="true" />连接诊断</NavLink>
        </nav>
      </aside>
      <div className="shell-content">
        <header className="topbar">
          <nav className="breadcrumbs" aria-label="当前位置">
            <ol>
              <li>服务控制台</li>
              <li aria-hidden="true" className="breadcrumb-separator">/</li>
              <li aria-current="page">{title}</li>
            </ol>
          </nav>
          <div className="topbar-actions">
            <div className="cc-tenant-toolbar" ref={setTenantToolbar} />
            <button type="button" className="cc-button theme-toggle" onClick={toggleTheme} aria-label={'切换' + nextTheme}>
              <span className={'theme-symbol ' + (mode === 'dark' ? 'sun-symbol' : 'moon-symbol')} aria-hidden="true" />
              {nextTheme}
            </button>
          </div>
        </header>
        <main id="main-content" tabIndex={-1} className="main-area">
          <TenantNavigationContext.Provider value={tenantNavigation}>
            <TenantToolbarContext.Provider value={tenantToolbar}>
              <Suspense fallback={<p className="cc-inline-state" role="status">正在加载页面…</p>}><Outlet /></Suspense>
            </TenantToolbarContext.Provider>
          </TenantNavigationContext.Provider>
        </main>
      </div>
    </div>
  )
}
