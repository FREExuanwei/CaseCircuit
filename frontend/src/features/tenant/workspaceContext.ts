import { useOutletContext } from 'react-router'
import type { Access, Organization } from '../../shared/api/workspace'

export type Workspace = {
  id: string
  organization: Organization
  access: Access
  can: (permission: string) => boolean
}

export const useOrganization = () => useOutletContext<Workspace>()
