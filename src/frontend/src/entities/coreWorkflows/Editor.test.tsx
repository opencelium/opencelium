import { StrictMode } from 'react'
import { render, screen, fireEvent, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { expect, it, vi } from 'vitest'
import { ApiFetchError } from '@shared/api/apiFetch'
import { invokerRequest } from '../coreInvokers/api'
import { useCoreWorkflow } from './context'
import Editor from './Editor'

vi.mock('../coreInvokers/api', () => ({ invokerRequest: vi.fn(), invokersApi: {} }))
vi.mock('../coreConnectors/api', () => ({ connectorsApi: { list: async () => [] } }))
vi.mock('@features/auth/useAuth', () => ({ useAuth: () => ({}) }))
vi.mock('./Workflows', () => ({ Failure: () => null }))
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }))
vi.mock('antd', () => ({ Spin: () => null, message: { warning: vi.fn(), success: vi.fn(), error: vi.fn() } }))
vi.mock('@features/workflow', () => ({
    default: function Canvas() {
        const { initial, issues, save } = useCoreWorkflow()!
        const submit = (mode: 'partial' | 'full') => save({ title: 'Edited', description: '' },
            initial.nodes, initial.edges, [], () => {}, mode)
        return <>
            <span>{initial.title}</span>
            <span>{issues.errors[0]?.nodeId}</span>
            <span>{issues.warnings[0]?.nodeId}</span>
            <button onClick={() => submit('partial')}>PATCH</button>
            <button onClick={() => submit('full')}>PUT</button>
        </>
    },
}))

const draft = { nodes: { one: { type: 'request', method: 'GET', url: 'https://example.org' } }, order: [{ alias: 'one' }] }
const read = (name: string, rev: string) => Response.json({ key: 'key', name, draft }, { headers: { ETag: rev } })
const valid = () => Response.json({ errors: [], warnings: [] })

it('checks before writing, blocks errors, reloads a stale revision and uses its ETag on retry', async () => {
    const { message } = await import('antd')
    const request = vi.mocked(invokerRequest)
    request.mockImplementation(async path => path === '/global-variables' ? Response.json([]) : read('Original', '"1"'))
    render(<StrictMode><MemoryRouter initialEntries={['/workflow/update/key']}>
        <Routes><Route path="/workflow/update/:connectionId" element={<Editor />} /></Routes>
    </MemoryRouter></StrictMode>)
    await screen.findByText('Original')
    expect(request.mock.calls.map(([path]) => path)).toEqual(['/workflows/key', '/global-variables'])
    request.mockClear()
    request.mockResolvedValueOnce(Response.json({
        errors: [{ message: 'Invalid', path: '/draft/order/0/alias' }],
        warnings: [{ alias: 'one', message: 'Warning', path: '/draft/nodes/one' }],
    }))
    fireEvent.click(screen.getByText('PATCH'))
    expect(await screen.findAllByText('core-one')).toHaveLength(2)
    expect(request).toHaveBeenCalledTimes(1)
    expect(request.mock.calls[0][0]).toBe('/workflows/check')
    expect(JSON.parse(String(request.mock.calls[0][1]?.body))).toEqual({ key: 'key', name: 'Edited', description: null, draft })

    request.mockResolvedValueOnce(valid()).mockRejectedValueOnce(new ApiFetchError('stale', { status: 412 }))
        .mockResolvedValueOnce(read('Reloaded', '"2"'))
    fireEvent.click(screen.getByText('PATCH'))
    await screen.findByText('Reloaded')
    expect(message.warning).toHaveBeenCalledWith('wf.stale')
    expect(request.mock.calls[2]).toEqual(['/workflows/key', {
        method: 'PATCH', headers: { 'If-Match': '"1"', 'Content-Type': 'application/json-patch+json' },
        body: JSON.stringify([{ op: 'replace', path: '/name', value: 'Edited' }]),
    }])
    expect(request.mock.calls[3][0]).toBe('/workflows/key')
    request.mockResolvedValueOnce(valid()).mockResolvedValueOnce(read('Edited', '"3"'))
    fireEvent.click(screen.getByText('PUT'))
    await waitFor(() => expect(message.success).toHaveBeenCalled())
    expect(request.mock.calls[4][0]).toBe('/workflows/check')
    expect(request.mock.calls[5]).toEqual(['/workflows/key', {
        method: 'PUT', headers: { 'If-Match': '"2"', 'Content-Type': 'application/json' },
        body: JSON.stringify({ name: 'Edited', description: null, draft }),
    }])
})
