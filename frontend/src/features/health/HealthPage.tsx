import { useQuery } from '@tanstack/react-query'
import { ApiError } from '../../shared/api/client'
import { getApplicationHealth } from './healthApi'

const localTime = new Intl.DateTimeFormat('zh-CN', {
  dateStyle: 'medium',
  timeStyle: 'medium',
})

function getFailureMessage(error: unknown) {
  if (error instanceof ApiError) {
    if (error.code === 'DEPENDENCY_UNAVAILABLE') return 'API 尚未就绪'
    if (error.kind === 'contract') return 'API 响应格式无效'
    if (error.kind === 'network' || (error.status !== undefined && error.status >= 500)) {
      return '无法连接 API'
    }
  }
  return '连接检查失败'
}

export function HealthPage() {
  const check = useQuery({
    queryKey: ['application-health'],
    queryFn: ({ signal }) => getApplicationHealth(signal),
    staleTime: 15_000,
  })
  const response = check.isSuccess ? check.data : undefined
  const problemId = check.error instanceof ApiError ? check.error.requestId : undefined
  const statusText = check.isFetching ? '正在检查连接'
    : check.isError ? getFailureMessage(check.error)
    : response ? 'API 可用'
    : '等待连接检查'
  const status = check.isFetching ? 'checking' : check.isError ? 'error' : response ? 'ready' : 'checking'

  return (
    <div className="health-page">
      <header className="page-heading">
        <div>
          <h1>连接诊断</h1>
          <p>检查应用就绪状态并追踪本次请求。</p>
        </div>
        <button type="button" className="cc-button cc-button-primary cc-button-large" disabled={check.isFetching}
          aria-label="重新检查" aria-busy={check.isFetching}
          onClick={() => { void check.refetch() }}>
          {check.isFetching ? '正在检查…' : '重新检查'}
        </button>
      </header>

      <section className="cc-surface service-panel" aria-labelledby="connection-title">
        <div className="cc-panel-heading">
          <div>
            <h2 id="connection-title">服务链路</h2>
            <code className="endpoint">GET /api/v1/health</code>
          </div>
          <div className="connection-status" data-state={status} role="status">
            <span className="status-dot" aria-hidden="true" />
            <span>{statusText}</span>
          </div>
        </div>

        <ol className="connection-path" aria-label="健康检查路径">
          <li className="path-node">
            <span className="node-icon browser-icon" aria-hidden="true" />
            <strong>浏览器</strong>
            <span className="node-note">发起请求</span>
          </li>
          <li className="path-line" aria-hidden="true" />
          <li className="path-node api-node">
            <span className="node-icon server-icon" aria-hidden="true" />
            <strong>CaseCircuit API</strong>
            <span className="node-note">读取就绪状态</span>
          </li>
          <li className="path-line" aria-hidden="true" />
          <li className="path-node">
            <span className="node-icon response-icon" aria-hidden="true">{'{ }'}</span>
            <strong>JSON 响应</strong>
            <span className="node-note">返回检查结果</span>
          </li>
        </ol>
        {check.isError && !check.isFetching && (
          <p className="connection-alert">
            <span aria-hidden="true">!</span>
            确认后端已启动，再选择重新检查。
          </p>
        )}
      </section>

      <section className="cc-surface check-panel" aria-labelledby="check-title" aria-busy={check.isFetching}>
        <div className="cc-panel-heading">
          <h2 id="check-title">请求详情</h2>
        </div>
        {response ? (
          <dl className="diagnostic-data has-trace">
            <div><dt>服务</dt><dd className="technical-value">{response.data.service}</dd></div>
            <div><dt>检查类型</dt><dd>就绪</dd></div>
            <div><dt>服务端检查时间</dt><dd><time dateTime={response.data.checkedAt}>{localTime.format(new Date(response.data.checkedAt))}</time></dd></div>
            <div className="trace-value"><dt>请求 ID</dt><dd className="request-id technical-value">{response.meta.requestId}</dd></div>
          </dl>
        ) : check.isFetching ? (
          <div className="check-skeleton" aria-hidden="true"><span /><span /></div>
        ) : problemId ? (
          <dl className="diagnostic-data has-trace">
            <div className="trace-value"><dt>请求 ID</dt><dd className="request-id technical-value">{problemId}</dd></div>
          </dl>
        ) : (
          <p className="check-empty">暂无可显示的检查结果。</p>
        )}
      </section>
    </div>
  )
}
