import { describe, expect, it } from 'vitest'
import { readStoredRequiredData } from './readStoredRequiredData'
import { mapInvokerToForm } from './mapInvokerToForm'
import { buildInvokerXml } from './invokerXml'
import type { Invoker } from '@entities/invoker/model/types'

const STORED = `<?xml version="1.0" encoding="UTF-8"?><invoker type="RESTful">
    <name>Snow</name>
    <requiredData>
        <item name="url" type="string" visibility="public"/>
        <item name="password" type="string" visibility="protected"/>
        <item name="basic" type="string" visibility="private">Basic {username:password}</item>
        <item name="odd" type="string" visibility="secret">x &amp; y</item>
    </requiredData>
</invoker>`

// what GET /invoker/{name} answers: private items left out, no visibility
const JSON_INVOKER = {
    name: 'Snow', description: '', authType: 'basic', hasManualSync: false, hint: '', icon: '',
    requiredData: { url: '', password: '', odd: 'x & y' }, operations: [],
} as Invoker

describe('readStoredRequiredData', () => {
    it('reads every item with its visibility and value, private ones included', () => {
        expect(readStoredRequiredData(STORED)).toEqual([
            { name: 'url', visibility: 'public', value: '' },
            { name: 'password', visibility: 'protected', value: '' },
            { name: 'basic', visibility: 'private', value: 'Basic {username:password}' },
            { name: 'odd', visibility: 'public', value: 'x & y' },
        ])
    })

    it('refuses a file it cannot parse', () => {
        expect(() => readStoredRequiredData('<invoker><requiredData></invoker>')).toThrow()
    })
})

describe('mapInvokerToForm required data', () => {
    it('uses the stored items over the JSON, and does not pass them on as a form field', () => {
        const form = mapInvokerToForm({ ...JSON_INVOKER, storedRequiredData: readStoredRequiredData(STORED) })

        expect(form.requiredData.map(({ name, visibility }) => `${name}:${visibility}`))
            .toEqual(['url:public', 'password:protected', 'basic:private', 'odd:public'])
        expect(form).not.toHaveProperty('storedRequiredData')
    })

    it('falls back to the JSON items as public without stored ones', () => {
        expect(mapInvokerToForm(JSON_INVOKER).requiredData.map(({ name }) => name)).toEqual(['url', 'password', 'odd'])
    })

    it('writes private and protected items back unchanged on an unchanged save', () => {
        const stored = readStoredRequiredData(STORED)
        const xml = buildInvokerXml(mapInvokerToForm({ ...JSON_INVOKER, storedRequiredData: stored }))

        expect(readStoredRequiredData(xml)).toEqual(stored)
    })
})
