import { Alert, Button, Input } from 'antd'
import { useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import type { FormEvent } from 'react'
import { usePaged } from '../../shared/api/workspace'
import { PageHeading } from '../../shared/api/workspaceUi'
import { useOrganization } from '../tenant/workspaceContext'
import { PagedContent, TicketAccessDenied } from '../tickets/TicketUi'
import { RevisionDialog, useRevisionPublication, ValidationFeedback } from './RevisionUi'
import { calendarApi, calendarKey } from './slaApi'
import type { BusinessCalendar, CalendarDraft, CalendarException, Interval } from './slaApi'

const days = ['周一', '周二', '周三', '周四', '周五', '周六', '周日']
const zones = ['UTC', ...Intl.supportedValuesOf('timeZone')]
const timeOfDay = /^(?:[01]\d|2[0-3]):[0-5]\d$/
const datePattern = /^\d{4}-\d{2}-\d{2}$/

export function BusinessCalendarsPage() {
  const { can } = useOrganization()
  return can('sla.manage') ? <CalendarManagement /> : <TicketAccessDenied />
}

function CalendarManagement() {
  const { id } = useOrganization()
  const client = useQueryClient()
  const calendars = usePaged<BusinessCalendar>([...calendarKey(id), 'latest'], calendarApi(id), true, 20, { latest: 'true' })
  const [editing, setEditing] = useState<BusinessCalendar | 'new' | null>(null)
  const [notice, setNotice] = useState('')
  async function refresh() {
    await client.invalidateQueries({ queryKey: calendarKey(id) })
    setEditing(null)
  }
  return <div className="ticket-page">
    <header className="ticket-page-header">
      <PageHeading title="工作日历"><Button type="primary" onClick={() => setEditing('new')}>新建日历</Button></PageHeading>
      <p className="cc-muted">配置组织的工作时段和例外日期。每次发布建立独立版本，供 SLA 策略引用。</p>
    </header>
    {notice && <Alert showIcon type="success" title={notice} />}
    <section className="cc-surface cc-panel" aria-label="工作日历版本">
      <PagedContent query={calendars} empty="暂无工作日历。新建日历后即可配置 SLA 策略。">{items => <ul className="cc-directory">
          {items.map(calendar => <li className="sla-directory-row" key={calendar.id}>
            <div className="cc-panel-title">
              <div>
                <strong className="cc-row-title">{calendar.key}</strong>
                <p className="cc-muted">{calendar.zoneId} · 版本 {calendar.revision}</p>
              </div>
              <Button aria-label={'编辑 ' + calendar.key + ' 日历'}
                onClick={() => setEditing(calendar)}>编辑并发布</Button>
            </div>
            <details className="sla-configuration-preview">
              <summary>配置预览</summary>
              <CalendarDetails calendar={calendar} />
            </details>
            {calendar.revision > 1 && <CalendarHistory current={calendar} />}
          </li>)}
        </ul>}</PagedContent>
    </section>
    {editing && <CalendarEditor original={editing === 'new' ? undefined : editing} close={() => setEditing(null)}
      refresh={refresh} onPublished={calendar => {
        setNotice(calendar.key + ' 的版本 ' + calendar.revision + ' 已发布。')
        void refresh()
      }} />}
  </div>
}

function CalendarHistory({ current }: { current: BusinessCalendar }) {
  const { id } = useOrganization()
  const [open, setOpen] = useState(false)
  const history = usePaged<BusinessCalendar>([...calendarKey(id), 'history', current.key], calendarApi(id), open,
    20, { calendarKey: current.key })
  return <details className="sla-configuration-preview" onToggle={event => setOpen(event.currentTarget.open)}>
    <summary>历史版本</summary>
    {open && <PagedContent query={history} empty="暂无历史版本。">{items => <div className="sla-history">
      {items.filter(item => item.revision < current.revision).sort((a, b) => b.revision - a.revision).map(calendar =>
        <details className="sla-configuration-preview" key={calendar.id}>
          <summary>版本 {calendar.revision} · {calendar.zoneId}</summary>
          <CalendarDetails calendar={calendar} />
        </details>)}
    </div>}</PagedContent>}
  </details>
}

function CalendarDetails({ calendar }: { calendar: BusinessCalendar }) {
  return <>
    {calendar.tzdbVersion && <p className="sla-calendar-rules">时区规则版本 {calendar.tzdbVersion}
      {calendar.rulesFrom && calendar.rulesUntil && <> · {calendar.rulesFrom} 至 {calendar.rulesUntil}</>}</p>}
    <CalendarPreview draft={calendar} />
  </>
}

function CalendarEditor({ original, close, refresh, onPublished }: {
  original?: BusinessCalendar; close: () => void; refresh: () => Promise<void>; onPublished: (calendar: BusinessCalendar) => void;
}) {
  const { id, organization } = useOrganization()
  const [draft, setDraft] = useState<CalendarDraft>(() => ({
    key: original?.key ?? '', baseRevision: original?.revision ?? 0, zoneId: original?.zoneId ?? organization.reportZone,
    weeklyIntervals: original?.weeklyIntervals ?? {}, exceptions: original?.exceptions ?? [],
  }))
  const [formError, setFormError] = useState('')
  const publication = useRevisionPublication<BusinessCalendar, CalendarDraft>(calendarApi(id), onPublished)

  function editDay(day: string, intervals: Interval[]) {
    setDraft(previous => ({ ...previous, weeklyIntervals: { ...previous.weeklyIntervals, [day]: intervals } }))
  }

  function editException(index: number, value: CalendarException) {
    setDraft(previous => ({ ...previous, exceptions: previous.exceptions.map((item, i) => i === index ? value : item) }))
  }

  function preview(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    const normalized = validate(draft)
    if (typeof normalized === 'string') { setFormError(normalized); return }
    setFormError('')
    publication.begin(normalized)
  }

  return <RevisionDialog title={original ? '发布日历新版本' : '新建工作日历'}
    confirmation={publication.confirmation ? '确认发布日历版本' : undefined}
    close={close} pending={publication.pending} back={publication.back} confirm={publication.confirm} error={publication.error}
    reload={publication.conflict ? refresh : undefined}
    preview={publication.confirmation && <>
      <p>发布 {publication.confirmation.key} 版本 {draft.baseRevision + 1}。使用既有日历版本的策略继续按原配置计时。</p>
      <CalendarPreview draft={publication.confirmation} />
    </>}>
    <form className="cc-form ticket-modal-form sla-editor" onSubmit={preview} noValidate>
      <div className="ticket-form-pair">
        <div className="cc-field"><label htmlFor="calendar-key">日历标识</label>
          <Input id="calendar-key" value={draft.key} readOnly={Boolean(original)} maxLength={50}
            onChange={event => setDraft({ ...draft, key: event.target.value })} />
          <small>使用小写字母、数字、短横线或下划线。</small>
        </div>
        <div className="cc-field"><label htmlFor="calendar-zone">时区</label>
          <Input id="calendar-zone" list="sla-time-zones" value={draft.zoneId} maxLength={80}
            placeholder="Asia/Shanghai" onChange={event => setDraft({ ...draft, zoneId: event.target.value })} />
          <datalist id="sla-time-zones">{zones.map(zone => <option key={zone} value={zone} />)}</datalist>
          <small>选择 IANA 时区，例如 Asia/Shanghai。</small>
        </div>
      </div>
      <fieldset className="cc-fieldset sla-week">
        <legend>每周工作时段</legend>
        <p className="cc-muted">按日历本地时间填写，结束时间可写 24:00。没有时段的日期为休息日。</p>
        {days.map((day, index) => {
          const code = String(index + 1)
          return <div className="sla-day" key={day}>
            <strong>{day}</strong>
            <IntervalEditor label={day} intervals={draft.weeklyIntervals[code] ?? []} onChange={values => editDay(code, values)} />
          </div>
        })}
      </fieldset>
      <fieldset className="cc-fieldset sla-exceptions">
        <legend>节假日与例外</legend>
        <p className="cc-muted">为某日配置替代时段，或留空以设为全天休息。</p>
        {draft.exceptions.map((exception, index) => {
          const suffix = index + 1
          const dateId = 'calendar-exception-date-' + suffix
          const labelId = 'calendar-exception-label-' + suffix
          return <div className="sla-exception" key={suffix}>
            <div className="cc-panel-title">
              <strong>例外 {suffix}</strong>
              <Button size="small" onClick={() => setDraft({ ...draft, exceptions: draft.exceptions.filter((_, i) => i !== index) })}
                aria-label={'移除例外日期 ' + suffix}>移除</Button>
            </div>
            <div className="ticket-form-pair">
              <div className="cc-field"><label htmlFor={dateId}>例外日期 {suffix}</label>
                <Input id={dateId} type="date" value={exception.date}
                  onChange={event => editException(index, { ...exception, date: event.target.value })} /></div>
              <div className="cc-field"><label htmlFor={labelId}>例外说明 {suffix}</label>
                <Input id={labelId} value={exception.label ?? ''} maxLength={100} placeholder="可选"
                  onChange={event => editException(index, { ...exception, label: event.target.value })} /></div>
            </div>
            <IntervalEditor label={'例外 ' + suffix} intervals={exception.intervals}
              onChange={intervals => editException(index, { ...exception, intervals })} />
          </div>
        })}
        <Button onClick={() => setDraft({ ...draft, exceptions: [...draft.exceptions, { date: '', intervals: [] }] })}>
          添加例外日期
        </Button>
      </fieldset>
      <ValidationFeedback message={formError} />
      <div className="cc-actions ticket-modal-actions">
        <Button onClick={close}>取消</Button><Button type="primary" htmlType="submit">发布日历版本</Button>
      </div>
    </form>
  </RevisionDialog>
}

function IntervalEditor({ label, intervals, onChange }: { label: string; intervals: Interval[]; onChange: (values: Interval[]) => void }) {
  function update(index: number, field: keyof Interval, value: string) {
    onChange(intervals.map((interval, i) => i === index ? { ...interval, [field]: value } : interval))
  }
  return <div className="sla-interval-editor">
    {intervals.map((interval, index) => <div className="sla-interval" key={index}>
      <Input aria-label={label + '开始时间 ' + (index + 1)} value={interval.start} placeholder="开始 HH:mm" maxLength={5}
        onChange={event => update(index, 'start', event.target.value)} />
      <Input aria-label={label + '结束时间 ' + (index + 1)} value={interval.end} placeholder="结束 HH:mm" maxLength={5}
        onChange={event => update(index, 'end', event.target.value)} />
      <Button size="small" aria-label={'移除' + label + '时段 ' + (index + 1)}
        onClick={() => onChange(intervals.filter((_, i) => i !== index))}>移除</Button>
    </div>)}
    <Button size="small" aria-label={'添加' + label + '时段'}
      onClick={() => onChange([...intervals, intervals.length ? { start: '', end: '' } : { start: '09:00', end: '17:00' }])}>
      添加时段
    </Button>
  </div>
}

function CalendarPreview({ draft }: { draft: Pick<CalendarDraft, 'weeklyIntervals' | 'exceptions'> }) {
  const show = (intervals?: Interval[]) => intervals?.length
    ? intervals.map(item => item.start + '–' + item.end).join('、') : '休息'
  return <div className="sla-calendar-preview">
    <dl>{days.map((day, index) => <div key={day}><dt>{day}</dt>
      <dd>{show(draft.weeklyIntervals[String(index + 1)])}</dd></div>)}</dl>
    {draft.exceptions.length > 0 && <ul>
      {draft.exceptions.map(exception => <li key={exception.date}>{exception.date} {exception.label ? exception.label + ' · ' : ''}{show(exception.intervals)}</li>)}
    </ul>}
  </div>
}

function validate(input: CalendarDraft): CalendarDraft | string {
  const key = input.key.trim()
  if (!/^[a-z0-9][a-z0-9_-]{0,49}$/.test(key)) return '请输入有效的日历标识。'
  const zoneId = input.zoneId.trim()
  try { new Intl.DateTimeFormat('en', { timeZone: zoneId }) } catch { return '请选择有效的 IANA 时区。' }
  if (!zoneId || /^[+-]/.test(zoneId)) return '请选择有效的 IANA 时区。'
  const weeklyIntervals: CalendarDraft['weeklyIntervals'] = {}
  for (const [index, label] of days.entries()) {
    const day = String(index + 1)
    const intervals = validateIntervals(input.weeklyIntervals[day] ?? [], label)
    if (typeof intervals === 'string') return intervals
    if (intervals.length) weeklyIntervals[day] = intervals
  }
  if (!Object.keys(weeklyIntervals).length) return '至少为一个工作日添加时段。'
  const exceptions: CalendarException[] = []
  for (const [index, exception] of input.exceptions.entries()) {
    if (!datePattern.test(exception.date)) return '请选择例外日期 ' + (index + 1) + '。'
    if (exceptions.some(item => item.date === exception.date)) return '每个例外日期只能配置一次。'
    const intervals = validateIntervals(exception.intervals, '例外日期 ' + exception.date)
    if (typeof intervals === 'string') return intervals
    const label = exception.label?.trim()
    exceptions.push({ date: exception.date, intervals, ...(label ? { label } : {}) })
  }
  return { key, baseRevision: input.baseRevision, zoneId, weeklyIntervals, exceptions }
}

function validateIntervals(input: Interval[], label: string): Interval[] | string {
  const intervals = input.map(({ start, end }) => ({ start: start.trim(), end: end.trim() }))
    .sort((a, b) => a.start.localeCompare(b.start))
  for (const [index, interval] of intervals.entries()) {
    if (!timeOfDay.test(interval.start) || (!timeOfDay.test(interval.end) && interval.end !== '24:00') || interval.start >= interval.end) {
      return label + '的工作时段无效。请填写同日内且结束晚于开始的时间。'
    }
    const previous = intervals[index - 1]
    if (previous && previous.end > interval.start) return label + '的工作时段重叠。'
  }
  return intervals
}
