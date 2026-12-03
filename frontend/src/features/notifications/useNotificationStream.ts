import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { expiredEvent } from '../../shared/api/workspace'
import { notificationApi, notificationKey } from './notificationApi'
import type { NotificationScope } from './notificationApi'

type StreamState = 'connecting' | 'connected' | 'unavailable'
const initialDelay = 1_000
const maximumDelay = 30_000

export function useNotificationStream({ id, membershipId }: NotificationScope, enabled: boolean) {
  const client = useQueryClient()
  const [status, setStatus] = useState<StreamState>('connecting')

  useEffect(() => {
    if (!enabled || typeof EventSource === 'undefined') return
    let stopped = false
    let source: EventSource | null = null
    let reconnect: number | undefined
    let invalidation: number | undefined
    let delay = initialDelay
    const key = notificationKey({ id, membershipId })

    function refresh() {
      if (stopped || invalidation !== undefined) return
      invalidation = window.setTimeout(() => {
        invalidation = undefined
        if (!stopped) void client.invalidateQueries({ queryKey: key })
      }, 100)
    }

    function disconnect() {
      const current = source
      source = null
      current?.close()
    }

    function schedule(wait: number) {
      if (stopped || reconnect !== undefined) return
      reconnect = window.setTimeout(() => {
        reconnect = undefined
        if (!stopped && navigator.onLine && !source) connect()
      }, wait)
    }

    function connect() {
      const current = new EventSource('/api/v1' + notificationApi(id) + '/stream', { withCredentials: true })
      source = current
      const ready = () => {
        if (stopped || source !== current) return
        setStatus('connected')
        delay = initialDelay
        refresh()
      }
      current.onopen = ready
      current.addEventListener('ready', ready)
      current.addEventListener('notifications-changed', () => { if (source === current) refresh() })
      current.onerror = () => {
        if (stopped || source !== current) return
        disconnect()
        setStatus('unavailable')
        refresh()
        schedule(delay)
        delay = Math.min(delay * 2, maximumDelay)
      }
    }

    function onOnline() {
      window.clearTimeout(reconnect)
      reconnect = undefined
      refresh()
      schedule(0)
    }

    function onOffline() {
      disconnect()
      setStatus('unavailable')
    }

    function dispose() {
      stopped = true
      window.clearTimeout(reconnect)
      window.clearTimeout(invalidation)
      disconnect()
    }

    setStatus('connecting')
    schedule(0)
    window.addEventListener('online', onOnline)
    window.addEventListener('offline', onOffline)
    window.addEventListener(expiredEvent, dispose)
    return () => {
      dispose()
      window.removeEventListener('online', onOnline)
      window.removeEventListener('offline', onOffline)
      window.removeEventListener(expiredEvent, dispose)
    }
  }, [client, enabled, id, membershipId])

  return enabled && typeof EventSource !== 'undefined' ? status : 'unavailable'
}
