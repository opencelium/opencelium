import React from 'react'
import { entityRegistry } from '@/engine/entity/EntityRegistry'
import { EntityWizard } from '@/engine/entity/runtime/EntityWizard'
import { useWizardSubmit } from './useWizardSubmit'
import { useWizardInitialValues } from './useWizardInitialValues'
import { WizardRecordFallback } from './WizardRecordFallback'
import { MasterPasswordGate } from '@features/master-password'
import { useI18n } from '@shared/i18n/hooks/useI18n'
import { Hint } from '@shared/ui/primitives/Hint'

interface Props {
    entityName: string
    identifier: string
    initialRecord?: unknown
    onSuccess?: () => void
    skipSuccessState?: boolean
    hideRecommendations?: boolean
    initialStepId?: string
}

const UpdateWizard: React.FC<Props> = ({
    entityName,
    identifier,
    initialRecord,
    onSuccess,
    skipSuccessState,
    hideRecommendations,
    initialStepId,
}) => {
    const entity = entityRegistry.get(entityName)
    if (!entity) throw new Error(`Entity "${entityName}" not found in registry`)

    const values = useWizardInitialValues(entity, initialRecord)

    const submit = useWizardSubmit({ entityName, mode: 'update', identifier })

    const handleSubmit = async (data: unknown) => {
        await submit(data)
        onSuccess?.()
    }

    if (values.status !== 'ready') return <WizardRecordFallback state={values} />

    return (
        <EntityWizard
            entityName={entityName}
            mode="update"
            initialValues={values.initialValues}
            onSubmit={handleSubmit}
            skipSuccessState={skipSuccessState}
            hideRecommendations={hideRecommendations}
            initialStepId={initialStepId}
            header={entity.wizard.modes?.update?.header || `${entity.name}: ${identifier}`}
            subheader={entity.wizard.modes?.update?.subheader}
        />
    )
}

export const GenericUpdateWizard: React.FC<Props> = (props) => {
    const { t: tCommon } = useI18n('common')
    const entity = entityRegistry.get(props.entityName)
    if (!entity?.wizard.modes?.update?.requiresMasterPassword) return <UpdateWizard {...props} />

    return (
        <MasterPasswordGate
            title={tCommon('masterPasswordGate.editRequired')}
            notConfigured={
                <div style={{ padding: 24 }}>
                    <Hint noPrefix type="warning">{tCommon('masterPasswordGate.notConfigured')}</Hint>
                </div>
            }
        >
            <UpdateWizard {...props} />
        </MasterPasswordGate>
    )
}
