import { useQuery, useQueryClient } from '@tanstack/react-query'
import { useCallback } from 'react'
import { loadSession, sessionKey } from '../../shared/api/workspace'

export function useSession(validate = true) {
  return useQuery({ queryKey: sessionKey, queryFn: ({ signal }) => loadSession(signal), enabled: validate, refetchOnWindowFocus: true })
}

export function useClearWorkspace() {
  const client = useQueryClient()
  return useCallback(async () => {
    await client.cancelQueries({ queryKey: ['workspace'] })
    client.removeQueries({ predicate: query => query.queryKey[0] === 'workspace' && query.queryKey[1] !== 'session' })
    client.setQueryData(sessionKey, null)
  }, [client])
}
