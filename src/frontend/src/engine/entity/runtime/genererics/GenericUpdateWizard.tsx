import React from 'react'
import { entityRegistry } from '@/engine/entity/EntityRegistry'
import { EntityWizard } from '@/engine/entity/runtime/EntityWizard'
import { useWizardSubmit } from './useWizardSubmit'
import { useWizardInitialValues } from './useWizardInitialValues'
import { WizardRecordFallback } from './WizardRecordFallback'

interface Props {
    entityName: string
    identifier: string
    initialRecord?: unknown
    onSuccess?: () => void
    skipSuccessState?: boolean
    hideRecommendations?: boolean
    initialStepId?: string
}

export const GenericUpdateWizard: React.FC<Props> = ({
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
