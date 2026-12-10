import { describe, expect, it } from 'vitest'
import { buildInvokerXml } from './invokerXml'
import { mapInvokerToForm } from './mapInvokerToForm'
import type { Invoker } from '@entities/invoker/model/types'

// Reads the XML the way the backend's InvokerParserImp does, so the round trip below fails when
// an element is written in a shape the backend would silently skip.
const children = (node: Element, name: string) => Array.from(node.children).filter((child) => child.tagName === name)
const child = (node: Element, name: string) => children(node, name).at(-1)
const cleanText = (node: Element) => (node.textContent ?? '').replace(/[\n\r]/g, '').trim()

function readFields(node: Element): Record<string, unknown> {
    const fields: Record<string, unknown> = {}
    children(node, 'field').forEach((field) => {
        const name = field.getAttribute('name') ?? ''
        const type = field.getAttribute('type')
        if (field.childNodes.length > 0 && (type === 'object' || type === 'array')) {
            if (type === 'object') fields[name] = readFields(field)
            else fields[name] = cleanText(field) ? cleanText(field).split(',') : [readFields(field)]
        } else if (type === 'array') {
            fields[name] = []
        } else {
            const text = cleanText(field)
            fields[name] = text === 'null' ? null : text
        }
    })
    return fields
}

const readHeader = (node: Element) => {
    const header = child(node, 'header')
    if (!header || header.children.length === 0) return null
    return Object.fromEntries(children(header, 'item').map((item) => [item.getAttribute('name'), item.textContent]))
}

const readBody = (node: Element) => {
    const body = child(node, 'body')
    if (!body || !body.hasAttributes() || body.childNodes.length === 0) return null
    return { data: body.getAttribute('data'), format: body.getAttribute('format'), type: body.getAttribute('type'),
        fields: readFields(body) }
}

function readInvoker(xml: string) {
    const doc = new DOMParser().parseFromString(xml, 'application/xml')
    expect(doc.getElementsByTagName('parsererror')).toHaveLength(0)
    const root = doc.documentElement
    return {
        requiredData: children(child(root, 'requiredData')!, 'item').map((item) => ({
            name: item.getAttribute('name'), type: item.getAttribute('type'),
            visibility: item.getAttribute('visibility'), value: item.textContent,
        })),
        operations: children(child(root, 'operations')!, 'operation').map((operation) => {
            const request = child(operation, 'request')!
            const response = child(operation, 'response')!
            const result = (node: Element) => ({ status: node.getAttribute('status'), header: readHeader(node), body: readBody(node) })
            return {
                name: operation.getAttribute('name'),
                // the backend fails on an operation without the attribute
                type: operation.getAttribute('type'),
                request: { method: child(request, 'method')!.textContent, endpoint: child(request, 'endpoint')!.textContent,
                    header: readHeader(request), body: readBody(request) },
                response: { success: result(child(response, 'success')!), fail: result(child(response, 'fail')!) },
            }
        }),
    }
}

const invoker = {
    name: 'Zammad',
    description: 'Helpdesk & support',
    authType: 'apikey',
    hasManualSync: false,
    hint: 'Read <docs>',
    icon: '',
    requiredData: { url: '', token: '' },
    operations: [
        {
            name: 'TicketCreate',
            type: 'test',
            request: {
                method: 'POST',
                endpoint: '{url}/api/v1/tickets?expand=true&x=1',
                header: { Authorization: 'Bearer {token}', 'Content-Type': 'application/json' },
                body: {
                    data: 'raw', format: 'json', type: 'object',
                    fields: {
                        title: '',
                        group: 'Users',
                        note: null,
                        tags: ['a', 'b'],
                        empty: [],
                        preferences: { idoit: { object_ids: [] } },
                        settings: {},
                        article: [{ subject: '', attachment: [{ filename: '', 'mime-type': '' }] }],
                    },
                },
            },
            response: {
                name: 'response',
                success: { status: '200', header: { 'X-Total': '{count}' }, body: { data: 'raw', format: 'json', type: 'object', fields: { id: '' } } },
                fail: { status: '401', header: {}, body: { data: 'raw', format: 'json', type: 'object', fields: null } },
            },
        },
    ],
} as unknown as Invoker

describe('buildInvokerXml', () => {
    const xml = buildInvokerXml(mapInvokerToForm(invoker) as unknown as Record<string, unknown>)
    const read = readInvoker(xml)
    const [operation] = read.operations

    it('writes headers so the backend reads them', () => {
        expect(operation.request.header).toEqual({ Authorization: 'Bearer {token}', 'Content-Type': 'application/json' })
        expect(operation.response.success.header).toEqual({ 'X-Total': '{count}' })
        expect(operation.response.fail.header).toBeNull()
    })

    it('keeps body fields with their nesting and values', () => {
        expect(operation.request.body).toEqual({ data: 'raw', format: 'json', type: 'object',
            fields: invoker.operations[0].request.body.fields })
        expect(operation.response.success.body?.fields).toEqual({ id: '' })
        expect(operation.response.fail.body).toBeNull()
    })

    it('writes an array body as the fields of one element, also when they are wrapped in a list', () => {
        const element = { id: '', name: '' }
        const arrayBody = (bodyJson: unknown) => buildInvokerXml({ ...(mapInvokerToForm(invoker) as unknown as Record<string, unknown>),
            operations: [{ ...(mapInvokerToForm(invoker) as unknown as { operations: Record<string, unknown>[] }).operations[0],
                response: { success: { status: '200', headersJson: '{}', format: 'json', data: 'raw', type: 'array',
                    bodyJson: JSON.stringify(bodyJson) } } }] })
        for (const bodyJson of [element, [element]]) {
            const success = readInvoker(arrayBody(bodyJson)).operations[0].response.success
            expect(success.body).toEqual({ data: 'raw', format: 'json', type: 'array', fields: element })
        }
    })

    it('writes required data as the backend reads it', () => {
        expect(read.requiredData).toEqual([
            { name: 'url', type: 'string', visibility: 'public', value: '' },
            { name: 'token', type: 'string', visibility: 'public', value: '' },
        ])
    })

    it('keeps the operation, its endpoint and the test flag', () => {
        expect(operation).toMatchObject({ name: 'TicketCreate', type: 'test',
            request: { method: 'POST', endpoint: '{url}/api/v1/tickets?expand=true&x=1' } })
    })

    it('writes the type of every operation, empty for one that is no connection test', () => {
        const plain = { ...invoker, operations: [{ ...invoker.operations[0], type: '' }] } as Invoker
        const [plainOperation] = readInvoker(buildInvokerXml(mapInvokerToForm(plain) as unknown as Record<string, unknown>)).operations
        expect(plainOperation.type).toBe('')
    })

    it('escapes text and attributes', () => {
        expect(xml).toContain('<description>Helpdesk &amp; support</description>')
        expect(xml).toContain('<hint>Read &lt;docs&gt;</hint>')
    })
})
