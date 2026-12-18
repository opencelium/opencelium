import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string, options?: Record<string, unknown>) => options?.name ? `${key}: ${options.name}` : key }) }))
const auth = vi.hoisted(() => ({ roles: ['ADMIN'] as string[] }))
vi.mock('@features/auth/useAuth', () => ({ useAuth: () => ({ normalizedUser: { roles: auth.roles }, user: { coreId: 'u', tenantId: 't' } }) }))
vi.mock('./CoreInvokerIcon', () => ({ CoreInvokerIcon: () => <span>icon</span> }))
vi.mock('./api', async importOriginal => ({ ...await importOriginal<typeof import('./api')>(), invokersApi: { list: vi.fn(), read: vi.fn(), patch: vi.fn(), replace: vi.fn(), operation: vi.fn(), upload: vi.fn(), check: vi.fn(), remove: vi.fn(), removeMany: vi.fn(), download: vi.fn(), access: vi.fn(), share: vi.fn(), uploadIcon: vi.fn(), removeIcon: vi.fn() }, saveDownload: vi.fn() }))
vi.mock('@shared/api/apiFetch', () => ({ ApiFetchError: class extends Error { status: number; code?: string; body?: unknown; constructor(message: string, init: { status: number; code?: string; body?: unknown }) { super(message); this.status = init.status; this.code = init.code; this.body = init.body } } }))
import { ApiFetchError } from '@shared/api/apiFetch'
import { invokersApi as api } from './api'
import CoreInvokersPage from './CoreInvokersPage'
import CoreInvokerDetailPage from './CoreInvokerDetailPage'
import { InvokerFilesDialog } from './InvokerFilesDialog'
import { InvokerAccessDialog } from './InvokerAccessDialog'
import type { AccessLevel } from './types'
const entry = (access: AccessLevel = 'admin') => ({ key: 'stable-key', name: 'Example', description: 'Description', tags: ['tag'], operations: 1, owner: 'owner', access, icon: null })
const form = { name: 'Example', description: 'Description', operations: [{ id: 'get', request: { method: 'GET' } }] }
const error = (code: string, body = {}) => new ApiFetchError('', { status: code === 'revision-mismatch' ? 412 : 400, code, body })
const mountDetail = () => render(<MemoryRouter initialEntries={['/invokers/stable-key']}><Routes><Route path="/invokers/:key" element={<CoreInvokerDetailPage />} /></Routes></MemoryRouter>)
beforeEach(() => {
    vi.stubGlobal('ResizeObserver', class { observe() {} unobserve() {} disconnect() {} })
    vi.clearAllMocks(); auth.roles = ['ADMIN']
    Object.defineProperty(window, 'matchMedia', { configurable: true, value: vi.fn(() => ({ matches: false, addListener: vi.fn(), removeListener: vi.fn(), addEventListener: vi.fn(), removeEventListener: vi.fn() })) })
    vi.mocked(api.list).mockResolvedValue([entry()]); vi.mocked(api.read).mockResolvedValue({ value: form, etag: '"3"' }); vi.mocked(api.patch).mockResolvedValue({ value: { ...form, name: 'Renamed' }, etag: '"4"' }); vi.mocked(api.access).mockResolvedValue({ owner: 'owner', entries: [{ user: 'reader', everyone: false, level: 'view' }] }); vi.mocked(api.share).mockResolvedValue({ owner: 'owner', entries: [] })
})
describe('Core invoker list', () => {
    it('shows summary and uses stable keys in detail links', async () => {
        render(<MemoryRouter><CoreInvokersPage /></MemoryRouter>); expect(await screen.findByRole('link', { name: 'Example' })).toHaveAttribute('href', '/invokers/stable-key'); expect(screen.getByText('Description')).toBeInTheDocument(); expect(screen.getByText('owner')).toBeInTheDocument(); expect(api.list).toHaveBeenCalledWith(false)
    })
    it('lets tenant admins list all invokers', async () => {
        render(<MemoryRouter><CoreInvokersPage /></MemoryRouter>); fireEvent.click(await screen.findByRole('checkbox', { name: 'invokers.all' })); await waitFor(() => expect(api.list).toHaveBeenCalledWith(true))
    })
    it('hides all switch and delete/access actions for a viewer', async () => {
        auth.roles = ['USER']; vi.mocked(api.list).mockResolvedValue([entry('view')]); render(<MemoryRouter><CoreInvokersPage /></MemoryRouter>); await screen.findByRole('link', { name: 'Example' }); expect(screen.queryByRole('checkbox', { name: 'invokers.all' })).not.toBeInTheDocument(); expect(screen.queryByRole('button', { name: 'invokers.delete' })).not.toBeInTheDocument(); expect(screen.queryByRole('button', { name: 'invokers.access' })).not.toBeInTheDocument(); expect(screen.getByRole('button', { name: 'invokers.download' })).toBeEnabled()
    })
    it('confirms a single deletion before sending it', async () => {
        render(<MemoryRouter><CoreInvokersPage /></MemoryRouter>); fireEvent.click(await screen.findByRole('button', { name: 'invokers.delete' })); expect(api.remove).not.toHaveBeenCalled(); const dialog = await screen.findByRole('dialog'); fireEvent.click(within(dialog).getByRole('button', { name: 'invokers.delete' })); await waitFor(() => expect(api.remove).toHaveBeenCalledWith('stable-key'))
    })
})
describe('Core invoker editor', () => {
    it('patches metadata with the read revision and adopts the new revision', async () => {
        mountDetail(); const name = await screen.findByRole('textbox', { name: 'invokers.name' }); fireEvent.change(name, { target: { value: 'Renamed' } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.save' })); await waitFor(() => expect(api.patch).toHaveBeenCalledWith('stable-key', { name: 'Renamed' }, '"3"'))
        await waitFor(() => expect(screen.getByRole('button', { name: 'invokers.save' })).toBeDisabled()); fireEvent.change(name, { target: { value: 'Again' } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.save' })); await waitFor(() => expect(api.patch).toHaveBeenLastCalledWith('stable-key', { name: 'Again' }, '"4"'))
    })
    it('keeps edits and prevents resubmission after a revision conflict', async () => {
        vi.mocked(api.patch).mockRejectedValueOnce(error('revision-mismatch')); mountDetail(); const name = await screen.findByRole('textbox', { name: 'invokers.name' }); fireEvent.change(name, { target: { value: 'My unsaved change' } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.save' })); await screen.findByText('invokers.conflictHelp'); expect(name).toHaveValue('My unsaved change'); expect(screen.getByRole('button', { name: 'invokers.save' })).toBeDisabled(); expect(api.read).toHaveBeenCalledTimes(1)
    })
    it.each(['invoker-name-in-use', 'invalid-invoker'])('shows inline name error for %s without discarding edits', async code => {
        vi.mocked(api.patch).mockRejectedValueOnce(error(code, { errors: [{ path: '$.name', code: 'name', message: 'Name invalid' }] })); mountDetail(); const name = await screen.findByRole('textbox', { name: 'invokers.name' }); fireEvent.change(name, { target: { value: 'Duplicate' } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.save' })); await waitFor(() => expect(name.closest('.ant-form-item')).toHaveClass('ant-form-item-has-error')); expect(name).toHaveValue('Duplicate')
    })
    it('replaces whole JSON with If-Match', async () => {
        vi.mocked(api.replace).mockResolvedValue({ value: form, etag: '"4"' }); mountDetail(); await screen.findByRole('textbox', { name: 'invokers.name' }); fireEvent.click(screen.getByRole('tab', { name: 'invokers.json' })); fireEvent.change(screen.getByRole('textbox', { name: 'invokers.json' }), { target: { value: JSON.stringify({ ...form, name: 'New' }) } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.save' })); await waitFor(() => expect(api.replace).toHaveBeenCalledWith('stable-key', { ...form, name: 'New' }, '"3"'))
    })
    it('replaces an operation with If-Match', async () => {
        vi.mocked(api.operation).mockResolvedValue({ value: { id: 'get', request: { method: 'POST' } }, etag: '"4"' }); mountDetail(); await screen.findByRole('textbox', { name: 'invokers.name' }); fireEvent.click(screen.getByRole('tab', { name: 'invokers.operation' })); fireEvent.change(screen.getByRole('textbox', { name: 'invokers.operationJson' }), { target: { value: '{"id":"get","request":{"method":"POST"}}' } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.save' })); await waitFor(() => expect(api.operation).toHaveBeenCalledWith('stable-key', 'get', { id: 'get', request: { method: 'POST' } }, '"3"'))
    })
    it('keeps viewer fields read-only and hides icon/ACL editing', async () => {
        vi.mocked(api.list).mockResolvedValue([entry('view')]); mountDetail(); expect(await screen.findByRole('textbox', { name: 'invokers.name' })).toBeDisabled(); expect(screen.queryByRole('button', { name: 'invokers.save' })).not.toBeInTheDocument(); expect(screen.queryByLabelText('invokers.uploadIcon')).not.toBeInTheDocument(); expect(screen.queryByRole('button', { name: 'invokers.access' })).not.toBeInTheDocument()
    })
})
describe('Invoker upload and check results', () => {
    it('shows each result, saved name, conversion, line, path and warning', async () => {
        vi.mocked(api.upload).mockResolvedValue([{ file: 'a.xml', result: 'created', name: 'Example_2', warnings: [{ code: 'name-in-use', message: 'Renamed' }] }, { file: 'b.xml', result: 'replaced', converted: true }, { file: 'c.xml', result: 'invalid', errors: [{ line: 2, path: '/invoker/name', code: 'name', message: 'Name invalid' }] }]); const uploaded = vi.fn(); render(<InvokerFilesDialog mode="upload" onClose={vi.fn()} onUploaded={uploaded} />)
        fireEvent.change(screen.getByLabelText('invokers.uploadFiles'), { target: { files: [new File([], 'a.xml')] } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.upload' })); expect(await screen.findByText('invokers.results.created')).toBeInTheDocument(); expect(screen.getByText('invokers.results.replaced')).toBeInTheDocument(); expect(screen.getByText('invokers.results.invalid')).toBeInTheDocument(); expect(screen.getByText('/invoker/name')).toBeInTheDocument(); expect(screen.getByText(/Renamed/)).toBeInTheDocument(); expect(uploaded).toHaveBeenCalled()
    })
    it('checks without invoking upload', async () => {
        vi.mocked(api.check).mockResolvedValue({ valid: false, errors: [{ line: 3, path: '/invoker', code: 'invalid', message: 'Invalid XML' }] }); render(<InvokerFilesDialog mode="check" onClose={vi.fn()} onUploaded={vi.fn()} />); fireEvent.change(screen.getByLabelText('invokers.checkFiles'), { target: { files: [new File([], 'check.xml')] } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.check' })); expect(await screen.findByText('Invalid XML')).toBeInTheDocument(); expect(api.upload).not.toHaveBeenCalled()
    })
})
describe('Invoker ACL', () => {
    it.each(['unknown-user', 'ambiguous-user', 'owner-access-entry'])('shows %s inside the access dialog', async code => {
        vi.mocked(api.share).mockRejectedValueOnce(error(code)); render(<InvokerAccessDialog invokerKey="key" onClose={vi.fn()} />); await screen.findByText('reader'); const inputs = screen.getAllByRole('textbox'); fireEvent.change(inputs[0], { target: { value: 'missing' } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.apply' })); expect(await screen.findByText(`invokers.errors.${code}`)).toBeInTheDocument(); expect(api.share).toHaveBeenCalledWith('key', { user: 'missing', level: 'view' })
    })
})
describe('Bulk deletion and access rules', () => {
    it.each(['access-denied', 'invoker-not-found'])('retains rows and lists names/keys on %s', async code => {
        vi.mocked(api.list).mockResolvedValue([{ ...entry(), key: 'a', name: 'Alpha' }, { ...entry(), key: 'b', name: 'Beta' }]); vi.mocked(api.removeMany).mockRejectedValueOnce(error(code, { keys: ['b'] }))
        render(<MemoryRouter><CoreInvokersPage /></MemoryRouter>); await screen.findByRole('link', { name: 'Alpha' }); const table = screen.getByRole('table'); fireEvent.click(within(table).getAllByRole('checkbox')[0]); fireEvent.click(screen.getByRole('button', { name: 'invokers.deleteSelected' })); const dialog = await screen.findByRole('dialog'); fireEvent.click(within(dialog).getByRole('button', { name: 'invokers.delete' })); await waitFor(() => expect(api.removeMany).toHaveBeenCalledWith(['a', 'b'])); expect(await within(dialog).findByText(`invokers.errors.${code}`)).toBeInTheDocument(); expect(within(dialog).getByText('b')).toBeInTheDocument(); expect(screen.getByRole('link', { name: 'Alpha' })).toBeInTheDocument(); expect(screen.getByRole('link', { name: 'Beta' })).toBeInTheDocument()
    })
    it('does not permit ACL changes to the owner', async () => {
        render(<InvokerAccessDialog invokerKey="key" onClose={vi.fn()} />); await screen.findByText('reader'); fireEvent.change(screen.getByRole('textbox'), { target: { value: 'owner' } }); expect(screen.getByRole('button', { name: 'invokers.apply' })).toBeDisabled(); expect(api.share).not.toHaveBeenCalled()
    })
    it('shows unmatched JSONPath errors while retaining the whole JSON draft', async () => {
        vi.mocked(api.replace).mockRejectedValueOnce(error('invalid-invoker', { errors: [{ path: '$.operations[0].request.method', code: 'method', message: 'Unsupported method' }] })); mountDetail(); await screen.findByRole('textbox', { name: 'invokers.name' }); fireEvent.click(screen.getByRole('tab', { name: 'invokers.json' })); const input = screen.getByRole('textbox', { name: 'invokers.json' }); const text = JSON.stringify({ ...form, name: 'Draft' }); fireEvent.change(input, { target: { value: text } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.save' })); expect(await screen.findByText('$.operations[0].request.method')).toBeInTheDocument(); expect(input).toHaveValue(text)
    })
})
describe('Shared invoker permission matrix', () => {
    it.each(['view', 'edit', 'delete', 'admin'] as const)('shows list actions for a normal user with %s access', async level => {
        auth.roles = ['USER']; vi.mocked(api.list).mockResolvedValue([entry(level)])
        render(<MemoryRouter><CoreInvokersPage /></MemoryRouter>)
        await screen.findByRole('link', { name: 'Example' })
        expect(screen.queryByRole('checkbox', { name: 'invokers.all' })).not.toBeInTheDocument()
        expect(screen.getByRole('button', { name: 'invokers.download' })).toBeEnabled()
        const deleteButton = screen.queryByRole('button', { name: 'invokers.delete' })
        const accessButton = screen.queryByRole('button', { name: 'invokers.access' })
        if (level === 'delete' || level === 'admin') expect(deleteButton).toBeEnabled(); else expect(deleteButton).not.toBeInTheDocument()
        if (level === 'admin') expect(accessButton).toBeEnabled(); else expect(accessButton).not.toBeInTheDocument()
        fireEvent.click(within(screen.getByRole('table')).getAllByRole('checkbox')[0])
        if (level === 'delete' || level === 'admin') expect(screen.getByRole('button', { name: 'invokers.deleteSelected' })).toBeEnabled()
        else expect(screen.getByRole('button', { name: 'invokers.deleteSelected' })).toBeDisabled()
    })
    it.each(['view', 'edit', 'delete', 'admin'] as const)('shows editor and icon actions for %s access independently of tenant roles', async level => {
        auth.roles = ['USER']; vi.mocked(api.list).mockResolvedValue([entry(level)]); mountDetail()
        const name = await screen.findByRole('textbox', { name: 'invokers.name' })
        if (level === 'view') { expect(name).toBeDisabled(); expect(screen.queryByLabelText('invokers.uploadIcon')).not.toBeInTheDocument() }
        else { expect(name).toBeEnabled(); expect(screen.getByLabelText('invokers.uploadIcon')).toBeEnabled(); expect(screen.getByRole('button', { name: 'invokers.save' })).toBeDisabled() }
        if (level === 'admin') expect(screen.getByRole('button', { name: 'invokers.access' })).toBeEnabled()
        else expect(screen.queryByRole('button', { name: 'invokers.access' })).not.toBeInTheDocument()
    })
    it.each(['edit', 'none'] as const)('changes an existing user ACL entry to %s', async level => {
        render(<InvokerAccessDialog invokerKey="key" onClose={vi.fn()} />); await screen.findByText('reader')
        fireEvent.mouseDown(screen.getByRole('combobox', { name: 'invokers.access reader' }))
        fireEvent.click(await screen.findByText(`invokers.levels.${level}`))
        await waitFor(() => expect(api.share).toHaveBeenCalledWith('key', { user: 'reader', level }))
    })
    it('adds Everyone, excludes admin, and removes its entry', async () => {
        const acl = { owner: 'owner', entries: [{ user: null, everyone: true, level: 'view' as const }] }
        vi.mocked(api.share).mockResolvedValueOnce(acl).mockResolvedValueOnce({ owner: 'owner', entries: [] })
        render(<InvokerAccessDialog invokerKey="key" onClose={vi.fn()} />); await screen.findByText('reader')
        fireEvent.mouseDown(screen.getAllByRole('combobox')[1])
        fireEvent.click(await screen.findByText('invokers.everyone'))
        fireEvent.mouseDown(screen.getByRole('combobox', { name: 'invokers.newLevel' }))
        await screen.findByText('invokers.levels.edit')
        expect(screen.queryByText('invokers.levels.admin')).not.toBeInTheDocument()
        fireEvent.click(screen.getByText('invokers.levels.edit'))
        fireEvent.click(screen.getByRole('button', { name: 'invokers.apply' }))
        await waitFor(() => expect(api.share).toHaveBeenCalledWith('key', { everyone: true, level: 'edit' }))
        const everyone = await screen.findByRole('combobox', { name: 'invokers.access invokers.everyone' })
        fireEvent.mouseDown(everyone); fireEvent.click((await screen.findAllByText('invokers.levels.none')).at(-1)!)
        await waitFor(() => expect(api.share).toHaveBeenLastCalledWith('key', { everyone: true, level: 'none' }))
    })
})

describe('API guide edge cases', () => {
    it('removes a metadata value with null and leaves unrelated fields out of PATCH', async () => {
        mountDetail(); const description = await screen.findByRole('textbox', { name: 'invokers.description' })
        fireEvent.change(description, { target: { value: '' } }); fireEvent.click(screen.getByRole('button', { name: 'invokers.save' }))
        await waitFor(() => expect(api.patch).toHaveBeenCalledWith('stable-key', { description: null }, '"3"'))
    })
    it('does not send a PATCH after a metadata change is reverted', async () => {
        mountDetail(); const name = await screen.findByRole('textbox', { name: 'invokers.name' })
        fireEvent.change(name, { target: { value: 'Temporary' } }); fireEvent.change(name, { target: { value: 'Example' } })
        fireEvent.click(screen.getByRole('button', { name: 'invokers.save' }))
        expect(api.patch).not.toHaveBeenCalled(); expect(screen.getByRole('button', { name: 'invokers.save' })).toBeDisabled()
    })
    it.each(['invoker-name-conflict', 'upload-failed'])('refreshes the list after a possibly partial upload: %s', async code => {
        vi.mocked(api.upload).mockRejectedValueOnce(error(code)); const reload = vi.fn()
        render(<InvokerFilesDialog mode="upload" onClose={vi.fn()} onUploaded={reload} />)
        fireEvent.change(screen.getByLabelText('invokers.uploadFiles'), { target: { files: [new File([], 'a.xml')] } })
        fireEvent.click(screen.getByRole('button', { name: 'invokers.upload' }))
        expect(await screen.findByText(`invokers.errors.${code}`)).toBeInTheDocument()
        expect(reload).toHaveBeenCalledTimes(1)
    })
    it('accepts omitted user/everyone properties in ACL responses', async () => {
        vi.mocked(api.access).mockResolvedValue({ owner: 'owner', entries: [{ user: 'reader', level: 'view' }, { everyone: true, level: 'edit' }] })
        render(<InvokerAccessDialog invokerKey="key" onClose={vi.fn()} />)
        expect(await screen.findByText('reader')).toBeInTheDocument()
        expect(screen.getByRole('combobox', { name: 'invokers.access invokers.everyone' })).toBeInTheDocument()
    })
})
