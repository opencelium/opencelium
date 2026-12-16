import { useEffect, useState } from 'react'
import type { EntityDefinition } from '@/engine/entity/EntityDefinition'

type FormValues = Record<string, unknown>

export type WizardInitialValues =
    | { status: 'loading' }
    | { status: 'failed' }
    | { status: 'ready'; initialValues: FormValues | undefined }

const toFormValues = (entity: EntityDefinition, record: unknown): FormValues =>
    (entity.api?.mapToForm ? entity.api.mapToForm(record) : record) as FormValues

/** The form values of a fetched record, after `api.completeRecord` when the entity has one. */
export function useWizardInitialValues(entity: EntityDefinition, initialRecord: unknown): WizardInitialValues {
    const completeRecord = entity.api?.completeRecord
    const [completed, setCompleted] = useState<WizardInitialValues>({ status: 'loading' })

    useEffect(() => {
        if (!completeRecord || !initialRecord) return
        // a refetched record keeps the form on the values it has until the new ones are complete
        let isCurrent = true
        completeRecord(initialRecord).then(
            (record) => isCurrent && setCompleted({ status: 'ready', initialValues: toFormValues(entity, record) }),
            () => isCurrent && setCompleted({ status: 'failed' }),
        )
        return () => {
            isCurrent = false
        }
    }, [completeRecord, initialRecord, entity])

    if (!initialRecord || !entity.api) return { status: 'ready', initialValues: undefined }
    if (!completeRecord) return { status: 'ready', initialValues: toFormValues(entity, initialRecord) }
    return completed
}
