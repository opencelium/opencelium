import { useEffect, useState } from 'react'
import { Alert } from 'antd'
import { GenericEntityList } from '@/engine/entity/runtime/genererics/GenericEntityList'
import { connectionDefinition } from '../connection/connection.definition'
import type { EntityDefinition } from '@/engine/entity/EntityDefinition'
import globalEn from '../globalVariable/i18n/en.json'
import globalDe from '../globalVariable/i18n/de.json'
import { i18n } from '@shared/i18n/config/i18n'
import { useTranslation } from 'react-i18next'
import { useAuth } from '@features/auth/useAuth'
import { ApiFetchError } from '@shared/api/apiFetch'
import { api } from './api'
import type { Summary } from './model'
for (const [language, translations] of Object.entries(connectionDefinition.i18n ?? {})) {
    i18n.addResourceBundle(
        language,
        'entities',
        { connection: translations, 'global-variable': language === 'de' ? globalDe : globalEn },
        true,
        true,
    )
}
export function Failure({ error }: { error: unknown }) {
    const { t } = useTranslation('auth')
    if (!error) return null
    const detail = error instanceof ApiFetchError ? (error.body as { detail?: string } | null)?.detail || error.code : null
    return <Alert showIcon type="error" title={detail || t('wf.failed')} />
}
export default function Workflows() {
    const roles = useAuth().normalizedUser?.roles ?? []
    const [rows, setRows] = useState<Summary[]>([]),
        [error, setError] = useState<unknown>(),
        [loading, setLoading] = useState(true)
    useEffect(() => {
        let live = true
        // StrictMode cleans up the first mount before this microtask runs.
        queueMicrotask(() => {
            if (!live) return
            void api
                .list()
                .then((data) => {
                    if (live) setRows(data)
                })
                .catch((e) => {
                    if (live) setError(e)
                })
                .finally(() => {
                    if (live) setLoading(false)
                })
        })
        return () => {
            live = false
        }
    }, [])
    const base = connectionDefinition
    const entity: EntityDefinition = {
        ...base,
        permissionComponent: undefined,
        fields: base.fields.filter((f) => ['title', 'description'].includes(f.name)),
        list: {
            ...base.list!,
            bulkDelete: undefined,
            headerActions: roles.some((r) => r === 'ADMIN' || r === 'MEMBER') ? base.list?.headerActions : [],
            actions: base.list?.actions
                ?.filter((a) => a.type === 'update' || a.type === 'delete')
                .map((a) =>
                    a.type === 'delete'
                        ? {
                              ...a,
                              field: 'id',
                              remove: async (id) => {
                                  await api.remove(id)
                                  setRows((rows) => rows.filter((r) => r.key !== id))
                              },
                          }
                        : { ...a, field: 'id' },
                ),
        },
    }
    return (
        <>
            <Failure error={error} />
            <GenericEntityList
                entityName="connection"
                syncUrl
                source={{ entity, isLoading: loading, data: rows.map((r) => ({ ...r, id: r.key, title: r.name })) }}
            />
        </>
    )
}
