import React from 'react'
import { Loading } from '@shared/ui/primitives/Loading/Loading'
import { Alert } from '@shared/ui/primitives/Alert'
import { useI18n } from '@shared/i18n/hooks/useI18n'
import type { WizardInitialValues } from './useWizardInitialValues'

type Props = { state: Exclude<WizardInitialValues, { status: 'ready' }> }

/** What an update / view wizard shows instead of the form while its record is not complete. */
export const WizardRecordFallback: React.FC<Props> = ({ state }) => {
    const { t: tCommon } = useI18n('common')
    switch (state.status) {
        case 'loading':
            return (
                <div style={{ display: 'flex', justifyContent: 'center', padding: 48 }}>
                    <Loading />
                </div>
            )
        case 'failed':
            return <Alert type="error" showIcon message={tCommon('notFound.entityIncomplete')} />
        default: {
            const _exhaustive: never = state
            return _exhaustive
        }
    }
}
