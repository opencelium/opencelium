export type AccessLevel = 'view' | 'execute' | 'edit' | 'delete' | 'admin'
export const levels: AccessLevel[] = ['view', 'execute', 'edit', 'delete', 'admin']
export const can = (access: AccessLevel | undefined, minimum: AccessLevel) => levels.indexOf(access as AccessLevel) >= levels.indexOf(minimum)
export type Proxy = { mode: 'inherit' | 'own' | 'none'; url?: string; username?: string; password?: string }
export type TestStep = { kind: string; id: string; name: string | null; outcome: string; statusCode: number | null; durationMs: number | null; reason: string | null; message: string | null }
export type TestResult = { status: 'not-tested' | 'ok' | 'auth-failed' | 'down'; testedAt: string | null; reason: string | null; statusCode: number | null; step: string | null; message: string | null; steps?: TestStep[] }
export type ConnectorItem = { key: string; name: string; description: string | null; invoker: string; owner: string | null; access: AccessLevel; test: TestResult }
export type Connector = Omit<ConnectorItem, 'access'> & { timeoutSeconds: number; tlsCertificateCheck: boolean; proxy: Proxy; values: Record<string, string>; missing: string[]; addresses: string[]; session: { status: 'active' | 'none'; expiresAt: string | null } }
export type ConfigItem = { name: string; access: 'public' | 'protected' | 'private'; required?: boolean | null; value?: string | null }
export type InvokerConfig = { config?: ConfigItem[] | null; test?: string | null; hint?: string | null }
export type ValidationIssue = { field?: string; item?: string; problem: string }
export type AccessEntry = { user?: string | null; everyone?: boolean; level: AccessLevel }
export type AccessView = { owner: string | null; entries: AccessEntry[] }
export type AccessChange = { user: string; level: AccessLevel | 'none' } | { everyone: true; level: Exclude<AccessLevel, 'admin'> | 'none' }
export type Revision = { value: Connector; etag: string }
export type CreateBody = { name: string; description?: string | null; invoker: string; timeoutSeconds?: number; tlsCertificateCheck?: boolean; proxy?: Proxy; values?: Record<string, string> }
export type ValuesPatch = { values?: Record<string, string | null>; tlsCertificateCheck?: boolean; acceptAddresses?: boolean; proxy?: Proxy | null }
