export type AccessLevel = 'view' | 'edit' | 'delete' | 'admin'
export type JsonObject = { [key: string]: unknown }
export type InvokerForm = JsonObject & { name: string; description?: string; hint?: string; license?: string; tags?: string[]; operations?: (JsonObject & { id: string })[] }
export type InvokerItem = { key: string; name: string; description: string | null; tags: string[]; operations: number; owner: string | null; access: AccessLevel; icon: string | null }
export type Issue = { line?: number | null; path?: string | null; code: string; message: string }
export type UploadItem = { file: string; key?: string; name?: string; result: 'created' | 'replaced' | 'invalid'; converted?: boolean; errors?: Issue[]; warnings?: Issue[] }
export type CheckResult = { valid: boolean; converted?: boolean; invoker?: InvokerForm; errors?: Issue[]; warnings?: Issue[] }
export type AccessEntry = { user?: string | null; everyone?: boolean; level: AccessLevel }
export type AccessView = { owner: string | null; entries: AccessEntry[] }
export type AccessChange = { user: string; level: AccessLevel | 'none' } | { everyone: true; level: Exclude<AccessLevel, 'admin'> | 'none' }
export type Revision<T> = { value: T; etag: string }
export const can = (access: AccessLevel | undefined, minimum: AccessLevel) => ['view', 'edit', 'delete', 'admin'].indexOf(access ?? '') >= ['view', 'edit', 'delete', 'admin'].indexOf(minimum)
