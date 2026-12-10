import { describe, expect, it } from 'vitest'
import { buildInvokerXml } from './invokerXml'
import { keepStoredInvokerParts } from './keepStoredInvokerParts'

const STORED = `<?xml version="1.0" encoding="UTF-8"?><invoker type="RESTful" version="2">
    <name>Snow</name>
    <description>old</description>
    <hint/>
    <icon>Snow.png</icon>
    <requiredData><item name="url" type="string" visibility="public"/></requiredData>
    <authType>basic</authType>
    <category_tags><item>CMDB</item></category_tags>
    <pagination><param name="limit">50</param></pagination>
    <operations>
        <operation name="LoginTest" type="test"><request/><response/></operation>
        <operation name="GetAll" type="page">
            <pagination><param name="link" ref="header.Link"/></pagination>
            <request><method>GET</method><endpoint>{url}/old</endpoint></request>
            <response/>
        </operation>
        <operation name="GetOne" type=""><request/><response/></operation>
    </operations>
</invoker>`

const operation = (name: string, testConnection = false) => ({
    name, endpoint: `{url}/${name}`, method: 'GET', testConnection,
    request: { headersJson: '{}', data: 'raw', format: 'json', type: 'object', bodyJson: '{}' },
    response: {
        success: { status: '200', headersJson: '{}', data: 'raw', format: 'json', type: 'object', bodyJson: '{}' },
        fail: { status: '400', headersJson: '{}', data: 'raw', format: 'json', type: 'object', bodyJson: '{}' },
    },
})

const build = (operations = [operation('LoginTest', true), operation('GetAll'), operation('GetOne')]) =>
    buildInvokerXml({
        name: 'Snow', description: 'new', hint: '', authType: 'basic',
        requiredData: [{ name: 'url', visibility: 'public', value: '' }],
        operations,
    })

const read = (xml: string) => new DOMParser().parseFromString(xml, 'application/xml').documentElement
const direct = (node: Element, name: string) => Array.from(node.children).filter((child) => child.nodeName === name)
const operationNamed = (root: Element, name: string) =>
    direct(direct(root, 'operations')[0], 'operation').find((op) => op.getAttribute('name') === name)!

describe('keepStoredInvokerParts', () => {
    it('keeps a paged operation paged with its own pagination', () => {
        const getAll = operationNamed(read(keepStoredInvokerParts(build(), STORED)), 'GetAll')

        expect(getAll.getAttribute('type')).toBe('page')
        expect(direct(getAll, 'pagination')).toHaveLength(1)
        expect(direct(getAll, 'pagination')[0].querySelector('param')?.getAttribute('ref')).toBe('header.Link')
    })

    it('keeps the invoker pagination, icon, tags and root attributes', () => {
        const root = read(keepStoredInvokerParts(build(), STORED))

        expect(direct(root, 'pagination')[0].textContent).toBe('50')
        expect(direct(root, 'icon')).toHaveLength(1)
        expect(direct(root, 'icon')[0].textContent).toBe('Snow.png')
        expect(direct(root, 'category_tags')[0].textContent).toBe('CMDB')
        expect(root.getAttribute('version')).toBe('2')
        expect(root.getAttribute('type')).toBe('RESTful')
    })

    it('takes what the wizard edits from the wizard', () => {
        const root = read(keepStoredInvokerParts(build(), STORED))

        expect(direct(root, 'description')[0].textContent).toBe('new')
        expect(direct(operationNamed(root, 'GetAll'), 'request')[0].querySelector('endpoint')?.textContent).toBe('{url}/GetAll')
        expect(direct(operationNamed(root, 'GetAll'), 'request')).toHaveLength(1)
    })

    it('lets the test switch decide between test and a plain operation', () => {
        const root = read(keepStoredInvokerParts(
            build([operation('LoginTest'), operation('GetAll', true), operation('GetOne', true)]), STORED))

        expect(operationNamed(root, 'LoginTest').getAttribute('type')).toBe('')
        expect(operationNamed(root, 'GetAll').getAttribute('type')).toBe('test')
        expect(operationNamed(root, 'GetOne').getAttribute('type')).toBe('test')
    })

    it('leaves a new or renamed operation as the wizard wrote it', () => {
        const root = read(keepStoredInvokerParts(build([operation('LoginTest', true), operation('GetEverything')]), STORED))

        expect(operationNamed(root, 'GetEverything').getAttribute('type')).toBe('')
        expect(direct(operationNamed(root, 'GetEverything'), 'pagination')).toHaveLength(0)
    })

    it('returns the wizard XML when the stored file cannot be read', () => {
        expect(keepStoredInvokerParts(build(), '<invoker><broken></invoker>')).toBe(build())
        expect(keepStoredInvokerParts(build(), '<connector/>')).toBe(build())
    })
})
