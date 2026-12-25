import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
vi.mock('@entities/coreInvokers/api', () => ({ invokerRequest: vi.fn() }))
vi.mock('@shared/api/apiFetch', () => ({
    ApiFetchError: class extends Error {
        status: number
        code?: string
        body?: unknown
        constructor(message: string, init: { status: number; code?: string; body?: unknown }) {
            super(message)
            this.status = init.status
            this.code = init.code
            this.body = init.body
        }
    },
}))
import { invokerRequest as request } from '@entities/coreInvokers/api'
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }))
import { ApiFetchError } from '@shared/api/apiFetch'
vi.mock('@features/auth/useAuth', () => ({ useAuth: () => ({ normalizedUser: { roles: ['MEMBER'] } }) }))
import CoreVariablesPage from './CoreVariablesPage'
import { Failure } from './Failure'
import { draft, prepare, toggleSecret } from './form'
import { variablesApi, type Variable } from './api'

const item: Variable = {
    name: 'Token',
    key: 'id',
    access: 'edit',
    owner: 'me',
    secret: true,
    value: '****',
    description: null,
    addresses: ['https://example.org:443'],
    workflows: null,
}
const response = (value: unknown) => new Response(JSON.stringify(value), { headers: { ETag: '"3"' } })
beforeEach(() => {
    vi.resetAllMocks()
    vi.stubGlobal(
        'ResizeObserver',
        class {
            observe() {}
            unobserve() {}
            disconnect() {}
        },
    )
    Object.defineProperty(window, 'matchMedia', {
        configurable: true,
        value: vi.fn(() => ({
            matches: false,
            addListener: vi.fn(),
            removeListener: vi.fn(),
            addEventListener: vi.fn(),
            removeEventListener: vi.fn(),
        })),
    })
})
describe('Global variables', () => {
    it('omits stored secrets, rejects masks and requires the secret for added addresses', () => {
        const data = draft(item)
        expect(prepare({ ...data, description: 'updated' }, item)).toEqual({ description: 'updated' })
        expect(prepare({ ...data, value: '****' }, item)).toBe('needValue')
        expect(prepare({ ...data, addresses: ['https://new.example'] }, item)).toBe('needValue')
        expect(prepare({ ...data, addresses: ['https://new.example/path'], value: 'token' }, item)).toBe('invalidAddresses')
    })
    it('keeps separate public and secret inputs when toggling twice', () => {
        const old = { ...item, secret: false, value: { count: 1 }, addresses: null }
        const data = draft(old)
        const secret = { ...data, ...toggleSecret(data) }
        expect(secret.value).toBe('')
        secret.value = 'private'
        const restored = { ...secret, ...toggleSecret(secret) }
        expect(restored.value).toBe('{"count":1}')
        expect(prepare(restored, old)).toEqual({})
        expect(toggleSecret(restored).value).toBe('private')
    })
    it('edits metadata without sending a literal mask from a non-secret value', () => {
        const old = { ...item, secret: false, addresses: null }
        expect(prepare({ ...draft(old), description: 'updated' }, old)).toEqual({ description: 'updated' })
        expect(prepare({ ...draft(item), secret: false, value: '****' }, item)).toBe('needValue')
    })
    it('does not expose or submit the secret draft after returning to public mode', async () => {
        const old = { ...item, secret: false, value: { count: 1 }, addresses: null }
        vi.mocked(request).mockImplementation(async (path) => {
            if (path === '/global-variables') return response([old])
            return response(path === '/workflows' ? [] : old)
        })
        render(<CoreVariablesPage />)
        fireEvent.click(await screen.findByText('connectors.edit'))
        const toggle = await screen.findByText('variables.secret')
        fireEvent.click(toggle)
        fireEvent.change(screen.getByLabelText('variables.value'), { target: { value: 'private' } })
        fireEvent.click(toggle)
        expect(screen.getByLabelText('variables.value')).toHaveValue('{"count":1}')
        fireEvent.change(screen.getByLabelText('connectors.description'), { target: { value: 'updated' } })
        fireEvent.click(screen.getByText('connectors.save'))
        await waitFor(() =>
            expect(request).toHaveBeenCalledWith(
                '/global-variables/id',
                expect.objectContaining({
                    method: 'PATCH',
                    body: '{"description":"updated"}',
                }),
            ),
        )
    })
    it('keeps JSON null and removes workflow limits', () => {
        const old = { ...item, secret: false, value: 42, addresses: null, workflows: ['a'] }
        expect(prepare({ ...draft(old), value: 'null', workflows: [] }, old)).toEqual({ value: null, workflows: null })
    })
    it('shares one entry without a revision', async () => {
        vi.mocked(request).mockResolvedValue(response({ entries: [] }))
        await variablesApi.share('id', { everyone: true, level: 'execute' })
        expect(request).toHaveBeenCalledWith('/global-variables/id/access', {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: '{"everyone":true,"level":"execute"}',
        })
    })
    it('masks secrets and hides actions above execute', async () => {
        vi.mocked(request).mockResolvedValue(response([{ ...item, access: 'execute', value: 'private' }]))
        render(<CoreVariablesPage />)
        await screen.findByText('****')
        expect(screen.queryByText('private')).toBeNull()
        for (const label of ['connectors.edit', 'connectors.delete', 'variables.share']) expect(screen.queryByText(label)).toBeNull()
    })
    it('shows readable workflows and hidden count', () => {
        render(
            <Failure
                error={
                    new ApiFetchError('', {
                        status: 409,
                        code: 'global-variable-in-use',
                        body: { workflows: [{ name: 'Sync contacts', key: 'abc' }], hidden: 2 },
                    })
                }
            />,
        )
        expect(screen.getByText('Sync contacts')).toBeInTheDocument()
        expect(screen.getByText('variables.hidden')).toBeInTheDocument()
    })
    it('patches with the quoted revision and reloads stale data', async () => {
        let stale = false
        vi.mocked(request).mockImplementation(async (path, opts) => {
            if (opts?.method === 'PATCH') {
                stale = true
                throw new ApiFetchError('', { status: 412 })
            }
            if (path === '/workflows') return response([])
            if (path === '/global-variables') return response([item])
            return response({ ...item, name: stale ? 'Latest' : 'Token' })
        })
        render(<CoreVariablesPage />)
        fireEvent.click(await screen.findByText('connectors.edit'))
        fireEvent.change(await screen.findByDisplayValue('Token'), { target: { value: 'Changed' } })
        fireEvent.click(screen.getByText('connectors.save'))
        await screen.findByDisplayValue('Latest')
        expect(screen.getByText('variables.stale')).toBeInTheDocument()
        expect(request).toHaveBeenCalledWith('/global-variables/id', {
            method: 'PATCH',
            headers: { 'Content-Type': 'application/json', 'If-Match': '"3"' },
            body: '{"name":"Changed"}',
        })
    })
})
