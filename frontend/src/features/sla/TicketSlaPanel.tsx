import { usePaged } from '../../shared/api/workspace'
import { useOrganization } from '../tenant/workspaceContext'
import { DateTime, PagedContent } from '../tickets/TicketUi'
import { ticketRoot, ticketUrl } from '../tickets/ticketApi'
import { duration, metricResults, metricStates } from './slaApi'
import type { SlaCycle, SlaMetric } from './slaApi'
import './sla.css'

export function TicketSlaPanel({ ticketId }: { ticketId: string }) {
  const { id, access } = useOrganization()
  const cycles = usePaged<SlaCycle>(
    [...ticketRoot(id), 'sla', ticketId, access.permissionCodes, access.membershipId],
    ticketUrl(id, ticketId) + '/sla', true, 20, {}, 30_000,
  )
  const checkedAt = cycles.data?.pages[0]?.meta.asOf
  return <section className="cc-surface cc-panel sla-ticket-panel" aria-labelledby="ticket-sla-title">
    <div className="cc-panel-title">
      <h2 id="ticket-sla-title">工单时效</h2>
      {checkedAt && <span className="cc-muted">核对时间 <DateTime value={checkedAt} /></span>}
    </div>
    <PagedContent query={cycles} empty="此工单暂无适用的 SLA 计时。">{items => {
      const [current, ...previous] = [...items].sort((a, b) => b.cycleNo - a.cycleNo)
      if (!current) return null
      return <>
        <article className="sla-cycle">
          <CycleHeader cycle={current} />
          <CycleMetrics cycle={current} />
        </article>
        {previous.length > 0 && <div className="sla-history">
          <h3>历史周期</h3>
          {previous.map(cycle => <details className="sla-cycle" key={cycle.cycleNo}>
            <summary><CycleHeader cycle={cycle} /></summary>
            <CycleMetrics cycle={cycle} />
          </details>)}
        </div>}
      </>
    }}</PagedContent>
  </section>
}

function CycleHeader({ cycle }: { cycle: SlaCycle }) {
  return <span className="sla-cycle-heading">
    <strong>第 {cycle.cycleNo} 轮</strong>
    <span className="cc-muted">{cycle.endedAt ? '已结束 ' : '开始于 '}
      <DateTime value={cycle.endedAt ?? cycle.openedAt} /></span>
  </span>
}

function CycleMetrics({ cycle }: { cycle: SlaCycle }) {
  return <>
    {cycle.lastResumedAt && <p className="cc-muted">最近恢复 <DateTime value={cycle.lastResumedAt} /></p>}
    <div className="sla-metric-grid">
      <Metric title="首次响应" value={cycle.response} />
      <Metric title="解决时效" value={cycle.resolution} />
    </div>
  </>
}

function Metric({ title, value }: { title: string; value?: SlaMetric | null }) {
  const name = value ? metricStates[value.state] ?? value.state : '不适用'
  const tone = value?.result === 'BREACHED' || value?.state === 'OVERDUE' ? 'danger'
    : value?.state === 'AT_RISK' ? 'warning' : value?.result === 'MET' ? 'success' : 'neutral'
  return <div className="sla-metric" data-tone={tone}>
    <div className="sla-metric-heading">
      <h4>{title}</h4><span className="sla-badge" data-tone={tone}>{name}</span>
    </div>
    {value ? <>
      <progress aria-label={title + '已用预算'} max={Math.max(1, value.budgetMinutes * 60)}
        value={Math.min(value.workSeconds, value.budgetMinutes * 60)} />
      <dl>
        <div><dt>已用工作时间</dt><dd>{duration(value.workSeconds)}</dd></div>
        <div><dt>工作时间预算</dt><dd>{duration(value.budgetMinutes * 60)}</dd></div>
        {(!value.completedAt && value.state !== 'CANCELLED') &&
          <div><dt>剩余工作时间</dt><dd>{duration(value.remainingSeconds)}</dd></div>}
        {value.dueAt && <div><dt>业务截止</dt><dd><DateTime value={value.dueAt} /></dd></div>}
        {value.pausedAt && <div><dt>暂停于</dt><dd><DateTime value={value.pausedAt} /></dd></div>}
        {value.completedAt && <div><dt>结束于</dt><dd><DateTime value={value.completedAt} /></dd></div>}
        {value.breachedAt && <div><dt>超时于</dt><dd><DateTime value={value.breachedAt} /></dd></div>}
        {value.result !== 'PENDING' && <div><dt>最终结果</dt><dd>{metricResults[value.result]}</dd></div>}
      </dl>
    </> : <p className="cc-muted">该周期没有首次响应计时。</p>}
  </div>
}
