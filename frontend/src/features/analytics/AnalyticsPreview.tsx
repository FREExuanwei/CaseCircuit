import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router'
import { read } from '../../shared/api/workspace'
import { Loading, RequestError } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { analyticsApi, analyticsKey, analyticsRoute, reportingWindow } from './analyticsApi'
import type { Trend } from './analyticsApi'

export function AnalyticsPreview() {
  const { id, organization, access } = useOrganization()
  const filters = reportingWindow(organization.reportZone, 7)
  const query = useQuery({
    queryKey: [...analyticsKey(id), 'preview', access.membershipId, access.permissionCodes, filters],
    queryFn: ({ signal }) => read<Trend>(analyticsApi(id) + '/trends?' + new URLSearchParams(filters), signal),
  })
  return <section className="cc-surface cc-panel" aria-labelledby="workbench-trends-title">
    <div className="cc-panel-title">
      <h2 id="workbench-trends-title">近 7 天工单趋势</h2>
      <Link to={analyticsRoute(id)}>查看运营分析</Link>
    </div>
    <RequestError error={query.error} retry={() => void query.refetch()} />
    {query.isPending && <Loading>正在加载工单趋势…</Loading>}
    {query.data && !query.isError && <div className="ticket-workbench-trends">
      <span>新增工单 <strong>{query.data.buckets.reduce((sum, item) => sum + item.submitted, 0)}</strong></span>
      <span>已解决周期 <strong>{query.data.buckets.reduce((sum, item) => sum + item.resolved, 0)}</strong></span>
    </div>}
  </section>
}
