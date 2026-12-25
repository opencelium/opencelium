import { Alert } from 'antd'
import { useTranslation } from 'react-i18next'
import { ApiFetchError } from '@shared/api/apiFetch'
import type { Workflow } from './api'

export function Failure({ error }: { error: unknown }) {
    const { t } = useTranslation('auth')
    if (!error) return null
    const code = error instanceof ApiFetchError ? error.code : undefined
    const body = (error instanceof ApiFetchError ? error.body : undefined) as
        { workflows?: Workflow[]; hidden?: number; errors?: { field: string; problem: string }[] } | undefined
    return (
        <Alert
            type="error"
            showIcon
            title={t(`variables.${code}`, { defaultValue: t('connectors.errors.request-failed') })}
            description={
                <>
                    {code === 'global-variable-in-use' && (
                        <>
                            <ul>
                                {body?.workflows?.map((w) => (
                                    <li key={w.key}>{w.name}</li>
                                ))}
                            </ul>
                            {!!body?.hidden && t('variables.hidden', { count: body.hidden })}
                        </>
                    )}
                    {body?.errors?.map(({ field, problem }, i) => (
                        <div key={i}>
                            {field} — {problem}
                        </div>
                    ))}
                </>
            }
        />
    )
}
