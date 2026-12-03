import { useEffect, useMemo, useRef, useState } from 'react'
import { init, use } from 'echarts/core'
import type { ComposeOption, EChartsType } from 'echarts/core'
import { BarChart, LineChart } from 'echarts/charts'
import type { BarSeriesOption, LineSeriesOption } from 'echarts/charts'
import { GridComponent, TooltipComponent } from 'echarts/components'
import type { GridComponentOption, TooltipComponentOption } from 'echarts/components'
import { SVGRenderer } from 'echarts/renderers'
import { useCaseCircuitTheme } from '../../app/theme'
import type { Trend } from './analyticsApi'

use([BarChart, LineChart, GridComponent, TooltipComponent, SVGRenderer])
type ChartOption = ComposeOption<BarSeriesOption | LineSeriesOption | GridComponentOption | TooltipComponentOption>

const dark = { text: '#a4b5ce', grid: '#293b54', series: ['#92b8ff', '#6ed8b1', '#f0ca89'] }
const light = { text: '#4e627d', grid: '#ccd9eb', series: ['#245bc9', '#176b59', '#8c5c0f'] }
const trendSeries = [
  { code: 'submitted', label: '已提交工单', symbol: 'circle', size: 12, pattern: 'solid', color: 0 },
  { code: 'resolved', label: '已解决工单', symbol: 'diamond', size: 9, pattern: 'dashed', color: 1 },
  { code: 'closed', label: '已关闭工单', symbol: 'triangle', size: 6, pattern: 'dotted', color: 2 },
] as const
type TrendCode = (typeof trendSeries)[number]['code']

function usePalette() {
  return useCaseCircuitTheme().mode === 'dark' ? dark : light
}

function Chart({ label, options, className = '' }: { label: string; options: ChartOption; className?: string }) {
  const container = useRef<HTMLDivElement>(null)
  const current = useRef<EChartsType | undefined>(undefined)
  const optionRef = useRef(options)
  useEffect(() => {
    optionRef.current = options
    current.current?.setOption(options, { notMerge: true })
  }, [options])
  useEffect(() => {
    const element = container.current
    if (!element) return
    let previousWidth = 0
    let previousHeight = 0
    let frame = 0
    function size() {
      frame = 0
      if (!element || !element.clientWidth || !element.clientHeight) return
      const { clientWidth, clientHeight } = element
      if (clientWidth === previousWidth && clientHeight === previousHeight) return
      previousWidth = clientWidth
      previousHeight = clientHeight
      if (current.current) { current.current.resize(); return }
      current.current = init(element, undefined, { renderer: 'svg' })
      current.current.setOption(optionRef.current)
    }
    size()
    const observer = new ResizeObserver(() => {
      if (!frame) frame = window.requestAnimationFrame(size)
    })
    observer.observe(element)
    return () => {
      observer.disconnect()
      if (frame) window.cancelAnimationFrame(frame)
      current.current?.dispose()
      current.current = undefined
    }
  }, [])
  return <div className={'report-chart ' + className} ref={container} role="img" aria-label={label} />
}

export function TrendChart({ buckets }: { buckets: Trend['buckets'] }) {
  const palette = usePalette()
  const [hidden, setHidden] = useState<TrendCode[]>([])
  const options = useMemo<ChartOption>(() => ({
    animation: false, color: palette.series,
    textStyle: { fontFamily: 'Segoe UI, Microsoft YaHei, sans-serif', color: palette.text },
    tooltip: { trigger: 'axis', renderMode: 'richText', confine: true },
    grid: { left: 43, right: 17, top: 16, bottom: 33 },
    xAxis: { type: 'category', data: buckets.map(item => item.date),
      axisLabel: { color: palette.text, formatter: (date: string) => date.slice(5), hideOverlap: true },
      axisLine: { lineStyle: { color: palette.grid } }, boundaryGap: false },
    yAxis: { type: 'value', minInterval: 1,
      axisLabel: { color: palette.text }, splitLine: { lineStyle: { color: palette.grid } } },
    series: trendSeries.filter(item => !hidden.includes(item.code)).map((item): LineSeriesOption => ({
      type: 'line', name: item.label, data: buckets.map(bucket => bucket[item.code]), showSymbol: buckets.length <= 10,
      symbol: item.symbol, symbolSize: item.size,
      itemStyle: { color: palette.series[item.color] },
      lineStyle: { type: item.pattern, color: palette.series[item.color] },
    })),
  }), [buckets, hidden, palette])
  return <>
    <Chart label="工单趋势图" options={options} className="report-trend-chart" />
    <div className="report-chart-legend" role="group" aria-label="工单趋势图例">
      {trendSeries.map(item => <button key={item.code} type="button" aria-pressed={!hidden.includes(item.code)}
        onClick={() => setHidden(current => current.includes(item.code) ? current.filter(code => code !== item.code) : [...current, item.code])}>
        <span aria-hidden="true" style={{ borderTopColor: palette.series[item.color], borderTopStyle: item.pattern }} />
        {item.label}
      </button>)}
    </div>
  </>
}

export function DistributionChart({ title, rows }: { title: string; rows: { label: string; count: number }[] }) {
  const palette = usePalette()
  const options = useMemo<ChartOption>(() => ({
    animation: false, color: palette.series,
    textStyle: { fontFamily: 'Segoe UI, Microsoft YaHei, sans-serif', color: palette.text },
    grid: { left: 86, right: 23, top: 12, bottom: 25 },
    tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' }, renderMode: 'richText', confine: true },
    xAxis: { type: 'value', minInterval: 1, axisLabel: { color: palette.text }, splitLine: { lineStyle: { color: palette.grid } } },
    yAxis: { type: 'category', inverse: true, data: rows.map(item => item.label),
      axisLabel: { color: palette.text, width: 77, overflow: 'truncate' },
      axisLine: { lineStyle: { color: palette.grid } }, axisTick: { show: false } },
    series: [{ type: 'bar', name: '工单数量', barMaxWidth: 16, data: rows.map(item => item.count) }],
  }), [palette, rows, title])
  return <Chart label={title + '图'} options={options} className="report-distribution-chart" />
}
