import { describe, expect, it } from 'vitest'
import { areInvokerOperationBodyTypesValid } from './invokerOperationValidation'

const operation = (type: string, bodyJson: string) => ({
    request: { format: 'json', type: 'object', bodyJson: '{}' },
    response: { success: { format: 'json', type, bodyJson }, fail: { format: 'json', type: 'object', bodyJson: '{}' } },
})

describe('areInvokerOperationBodyTypesValid', () => {
    // Zammad's UserList as the backend returns it: an array body described by one element's fields.
    it('takes an array body described by the fields of one element', () => {
        expect(areInvokerOperationBodyTypesValid([operation('array', '{"id":"","email":""}')])).toBe(true)
    })

    it('takes an array body written as a list', () => {
        expect(areInvokerOperationBodyTypesValid([operation('array', '[{"id":""}]')])).toBe(true)
    })

    it('refuses an object body written as a list or a plain value', () => {
        expect(areInvokerOperationBodyTypesValid([operation('object', '[{"id":""}]')])).toBe(false)
        expect(areInvokerOperationBodyTypesValid([operation('array', '"text"')])).toBe(false)
    })

    it('leaves non-JSON and unparsable bodies to other checks', () => {
        expect(areInvokerOperationBodyTypesValid([{ response: { success: { format: 'xml', type: 'array', bodyJson: '<a/>' } } }])).toBe(true)
        expect(areInvokerOperationBodyTypesValid([operation('array', '{ not json')])).toBe(true)
    })
})
