import { describe, expect, it } from 'vitest'
import { renderHook, waitFor } from '@testing-library/react'
import type { EntityDefinition } from '@/engine/entity/EntityDefinition'
import { useWizardInitialValues } from './useWizardInitialValues'

const entityWith = (api: Partial<NonNullable<EntityDefinition['api']>>) =>
    ({ api: { baseUrl: '/x', identifierField: 'id', resolveIdentifier: async () => [], ...api } }) as EntityDefinition

describe('useWizardInitialValues', () => {
    it('maps the record right away without completeRecord', () => {
        const entity = entityWith({ mapToForm: (record: { a: number }) => ({ b: record.a }) })
        const { result } = renderHook(() => useWizardInitialValues(entity, { a: 1 }))

        expect(result.current).toEqual({ status: 'ready', initialValues: { b: 1 } })
    })

    it('waits for completeRecord, then maps the completed record', async () => {
        const record = { a: 1 }
        const entity = entityWith({
            completeRecord: async (r) => ({ ...(r as object), c: 2 }),
            mapToForm: (r: unknown) => r,
        })
        const { result } = renderHook(() => useWizardInitialValues(entity, record))

        expect(result.current).toEqual({ status: 'loading' })
        await waitFor(() => expect(result.current).toEqual({ status: 'ready', initialValues: { a: 1, c: 2 } }))
    })

    it('fails instead of showing the incomplete record', async () => {
        const record = { a: 1 }
        const entity = entityWith({ completeRecord: () => Promise.reject(new Error('no xml')) })
        const { result } = renderHook(() => useWizardInitialValues(entity, record))

        await waitFor(() => expect(result.current).toEqual({ status: 'failed' }))
    })
})
