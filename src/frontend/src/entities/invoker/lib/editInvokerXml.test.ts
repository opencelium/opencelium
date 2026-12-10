import { describe, expect, it } from 'vitest'
import { checkInvokerXml } from './editInvokerXml'

const invoker = (name: string, extra = '') =>
    `<?xml version="1.0" encoding="UTF-8"?><invoker type="RESTful">\n    <name>${name}</name>\n    <icon/>${extra}\n</invoker>`

describe('checkInvokerXml', () => {
    it('accepts the stored file and edits that keep the name', () => {
        expect(checkInvokerXml(invoker('fake_api'), 'fake_api')).toBeNull()
        expect(checkInvokerXml(invoker('fake_api', '<hint>changed</hint>'), 'fake_api')).toBeNull()
    })

    it('compares the name the way the backend does: trimmed, spaces collapsed, any case', () => {
        expect(checkInvokerXml(invoker('  Fake   API '), 'fake api')).toBeNull()
    })

    it('refuses a renamed invoker, which the backend would store as a second one', () => {
        expect(checkInvokerXml(invoker('other_api'), 'fake_api'))
            .toEqual({ kind: 'nameChanged', original: 'fake_api', edited: 'other_api' })
    })

    it('refuses a missing or empty name and another root element', () => {
        expect(checkInvokerXml('<invoker><hint/></invoker>', 'fake_api')).toEqual({ kind: 'missingName' })
        expect(checkInvokerXml(invoker(' '), 'fake_api')).toEqual({ kind: 'missingName' })
        expect(checkInvokerXml('<connector><name>fake_api</name></connector>', 'fake_api')).toEqual({ kind: 'root' })
    })

    it('reads a nested <name> only at the top level', () => {
        expect(checkInvokerXml('<invoker><operation><name>fake_api</name></operation></invoker>', 'fake_api'))
            .toEqual({ kind: 'missingName' })
    })

    it('reports broken XML as a syntax problem', () => {
        expect(checkInvokerXml('<invoker><name>fake_api</name>', 'fake_api')?.kind).toBe('syntax')
        expect(checkInvokerXml('<invoker><name>a</nam></invoker>', 'a')?.kind).toBe('syntax')
    })
})
