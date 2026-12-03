import { ApiError } from './client'

const messages: Record<string, string> = {
  NETWORK_UNAVAILABLE: '无法连接 API，请检查服务后重试。',
  AUTH_REQUIRED: '会话已失效，请重新登录。',
  FORBIDDEN: '当前角色没有执行此操作的权限。',
  CSRF_INVALID: '安全校验已失效，请重试。',
  RESOURCE_NOT_FOUND: '该资源当前不可访问。',
  INVITATION_NOT_AVAILABLE: '邀请不可用，请核对邮箱与邀请码，或联系组织管理员。',
  INVITATION_USED: '该邀请已经使用。',
  RATE_LIMITED: '请求过于频繁，请在一分钟后重试。',
  REGISTRATION_UNAVAILABLE: '注册暂不可用，请联系管理员。',
  VALIDATION_ERROR: '请检查字段格式或填写要求。',
  PROTECTED_OWNER: '请先将所有权转让给另一名有效成员。',
  PROTECTED_ACCOUNT: '该账号承担组织或平台治理职责，无法停用。',
  ALREADY_EXISTS: '已有相同记录，请检查列表后重试。',
  INVALID_CURSOR: '列表已更新，请刷新后继续。',
  IDEMPOTENCY_CONFLICT: '该操作键已有不同的请求，请更新页面后重试。',
  VERSION_MISMATCH: '工单已由其他成员更新。请刷新工单后确认并重试。',
  PRECONDITION_REQUIRED: '缺少工单版本，请刷新工单后重试。',
  TICKET_STATE_CONFLICT: '当前工单状态已变化，请刷新工单后查看可用操作。',
  ASSIGNEE_INVALID: '该处理人员当前不可选，请重新选择。',
  CATEGORY_INVALID: '该分类当前不可选，请重新选择。',
  CATEGORY_INACTIVE: '该分类已停用，请重新选择。',
  REVISION_CONFLICT: '配置已有新版本。请加载最新版本，核对后重新发布。',
  REOPEN_WINDOW_EXPIRED: '工单的重开期限已结束。',
  SLA_CONFIGURATION_INVALID: '无法使用此日历或策略计算时效，请核对配置。',
  SLA_PRIORITY_FROZEN: '当前工单的时效已固定，无法调整优先级。',
  ATTACHMENT_NOT_READY: '附件尚未通过扫描，当前无法下载。',
  ATTACHMENT_LIMIT: '已达到此工单的附件数量或容量限制。',
  MEDIA_TYPE_UNSUPPORTED: '文件的类型或实际内容不在允许范围内。',
  FILE_TOO_LARGE: '文件超过 10 MiB 的大小限制。',
}

export function requestErrorInfo(error: unknown, login = false) {
  const apiError = error instanceof ApiError ? error : undefined
  const message = login && apiError?.status === 401
    ? '邮箱或密码错误，或账户不可用。'
    : messages[apiError?.code ?? ''] || '请求处理失败，请稍后重试。'
  return { message, requestId: apiError?.requestId }
}
