/** Load component modules outside the timed DOM assertions. Browser checks cover cold chunk loading. */
export async function prepareWorkspaceRoutes() {
  await Promise.all([
    import('../features/identity/AuthPage'),
    import('../features/identity/IdentityPages'),
    import('../features/tenant/OrganizationPages'),
  ])
}
