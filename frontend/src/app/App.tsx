import { lazy } from 'react'
import { Link, Navigate, Route, Routes, useParams } from 'react-router'
import { useOrganization } from '../features/tenant/workspaceContext'
import { Shell } from './Shell'
import { CaseCircuitTheme } from './theme'
import { tenantRoute } from '../shared/routes'

const HealthPage = lazy(() => import('../features/health/HealthPage').then(module => ({ default: module.HealthPage })))
const AuthPage = lazy(() => import('../features/identity/AuthPage').then(module => ({ default: module.AuthPage })))
const RequireSession = lazy(() => import('../features/identity/IdentityPages').then(module => ({ default: module.RequireSession })))
const AccountPage = lazy(() => import('../features/identity/AccountPage').then(module => ({ default: module.AccountPage })))
const JoinOrganization = lazy(() => import('../features/tenant/OrganizationPages').then(module => ({ default: module.JoinOrganization })))
const OrganizationBoundary = lazy(() => import('../features/tenant/OrganizationPages').then(module => ({ default: module.OrganizationBoundary })))
const OrganizationList = lazy(() => import('../features/tenant/OrganizationPages').then(module => ({ default: module.OrganizationList })))
const OrganizationOverview = lazy(() => import('../features/tenant/OrganizationPages').then(module => ({ default: module.OrganizationOverview })))
const TicketDashboard = lazy(() => import('../features/tickets/TicketDashboard').then(module => ({ default: module.TicketDashboard })))
const TicketListPage = lazy(() => import('../features/tickets/TicketListPage').then(module => ({ default: module.TicketListPage })))
const TicketFormPage = lazy(() => import('../features/tickets/TicketFormPage').then(module => ({ default: module.TicketFormPage })))
const TicketDetailPage = lazy(() => import('../features/tickets/TicketDetailPage').then(module => ({ default: module.TicketDetailPage })))
const TicketCategoriesPage = lazy(() => import('../features/tickets/TicketCategoriesPage').then(module => ({ default: module.TicketCategoriesPage })))
const BusinessCalendarsPage = lazy(() => import('../features/sla/BusinessCalendarsPage').then(module => ({ default: module.BusinessCalendarsPage })))
const SlaPoliciesPage = lazy(() => import('../features/sla/SlaPoliciesPage').then(module => ({ default: module.SlaPoliciesPage })))
const NotificationPage = lazy(() => import('../features/notifications/NotificationPage').then(module => ({ default: module.NotificationPage })))
const AnalyticsPage = lazy(() => import('../features/analytics/AnalyticsPage').then(module => ({ default: module.AnalyticsPage })))
const MembersPage = lazy(() => import('../features/admin/OrganizationAdmin').then(module => ({ default: module.MembersPage })))
const RolesPage = lazy(() => import('../features/admin/OrganizationAdmin').then(module => ({ default: module.RolesPage })))
const OrganizationAuditPage = lazy(() => import('../features/admin/OrganizationAdmin').then(module => ({ default: module.OrganizationAuditPage })))
const PlatformBoundary = lazy(() => import('../features/admin/PlatformPages').then(module => ({ default: module.PlatformBoundary })))
const PlatformDirectory = lazy(() => import('../features/admin/PlatformPages').then(module => ({ default: module.PlatformDirectory })))
const PlatformAuditPage = lazy(() => import('../features/admin/PlatformPages').then(module => ({ default: module.PlatformAuditPage })))

function Workbench() {
  return <section className="cc-surface cc-panel" aria-label="服务工单工作台">
    <div className="cc-page-heading"><h1>工作台</h1></div>
    <p className="cc-muted">进入所属组织，提交服务请求并查看处理进度。</p>
    <div className="cc-actions"><Link className="cc-action" to="/organizations">进入组织工作台</Link></div>
  </section>
}

function OrganizationHome() {
  const { can } = useOrganization()
  const hasTickets = ['ticket.read.self', 'ticket.read.assigned', 'ticket.read.tenant', 'ticket.create'].some(can)
  return hasTickets ? <TicketDashboard /> : <OrganizationOverview />
}

function TenantAlias({ path = '', detail = false }: { path?: string; detail?: boolean }) {
  const { tenantId = '', ticketId = '' } = useParams()
  return <Navigate replace to={tenantRoute(tenantId) + path + (detail ? '/' + encodeURIComponent(ticketId) : '')} />
}

function ProcessingAlias() {
  const { id, can } = useOrganization()
  const list = can('ticket.read.tenant') ? 'queue' : can('ticket.read.assigned') ? 'assigned' : 'mine'
  return <Navigate replace to={tenantRoute(id) + '/tickets/' + list} />
}

export function App() {
  return (
    <CaseCircuitTheme>
      <Routes>
        <Route element={<Shell />}>
          <Route index element={<Workbench />} />
          <Route path="workbench" element={<Navigate replace to="/" />} />
          <Route path="health" element={<HealthPage />} />
          <Route path="login" element={<AuthPage key="login" />} />
          <Route path="register" element={<AuthPage key="register" register />} />
          <Route element={<RequireSession />}>
            <Route path="account" element={<AccountPage />} />
            <Route path="organizations" element={<OrganizationList />} />
            <Route path="join" element={<JoinOrganization />} />
            <Route path="t/:tenantId" element={<OrganizationBoundary />}>
              <Route index element={<OrganizationHome />} />
              <Route path="workbench" element={<ProcessingAlias />} />
              <Route path="settings" element={<OrganizationOverview />} />
              <Route path="tickets" element={<TenantAlias path="/tickets/mine" />} />
              <Route path="tickets/mine" element={<TicketListPage scope="mine" />} />
              <Route path="tickets/assigned" element={<TicketListPage scope="assigned" />} />
              <Route path="tickets/queue" element={<TicketListPage scope="queue" />} />
              <Route path="tickets/new" element={<TicketFormPage />} />
              <Route path="tickets/:ticketId" element={<TicketDetailPage />} />
              <Route path="tickets/:ticketId/edit" element={<TicketFormPage edit />} />
              <Route path="requests" element={<TenantAlias path="/tickets/mine" />} />
              <Route path="requests/new" element={<TenantAlias path="/tickets/new" />} />
              <Route path="requests/:ticketId" element={<TenantAlias path="/tickets" detail />} />
              <Route path="admin/categories" element={<TicketCategoriesPage />} />
              <Route path="admin/calendars" element={<BusinessCalendarsPage />} />
              <Route path="admin/sla" element={<SlaPoliciesPage />} />
              <Route path="notifications" element={<NotificationPage />} />
              <Route path="analytics" element={<AnalyticsPage />} />
              <Route path="admin/members" element={<MembersPage />} />
              <Route path="admin/roles" element={<RolesPage />} />
              <Route path="admin/audit" element={<OrganizationAuditPage />} />
            </Route>
            <Route path="platform" element={<PlatformBoundary />}>
              <Route path="users" element={<PlatformDirectory key="users" account />} />
              <Route path="tenants" element={<PlatformDirectory key="tenants" />} />
              <Route path="audit" element={<PlatformAuditPage />} />
            </Route>
          </Route>
          <Route path="*" element={
            <section className="cc-surface not-found">
              <span className="not-found-code" aria-hidden="true">404</span>
              <h1>页面不存在</h1>
              <p>请检查地址，或返回工作台继续。</p>
              <Link to="/" className="cc-action">返回工作台</Link>
            </section>
          } />
        </Route>
      </Routes>
    </CaseCircuitTheme>
  )
}
