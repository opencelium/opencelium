import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { beforeEach, describe, expect, it, vi } from 'vitest'
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }))
const auth = vi.hoisted(() => ({ roles: ['ADMIN'] as string[] }))
vi.mock('@features/auth/useAuth', () => ({ useAuth: () => ({ normalizedUser: { roles: auth.roles }, user: { username: 'owner' } }) }))
vi.mock('./api', () => ({ connectorsApi: { list: vi.fn(), read: vi.fn(), create: vi.fn(), patch: vi.fn(), values: vi.fn(), test: vi.fn(), remove: vi.fn(), removeMany: vi.fn(), access: vi.fn(), share: vi.fn() } }))
vi.mock('@entities/coreInvokers/api', () => ({ invokersApi: { list: vi.fn(), read: vi.fn() } }))
vi.mock('@shared/api/apiFetch', () => ({ ApiFetchError: class extends Error { status: number; code?: string; body?: unknown; constructor(message: string, init: { status: number; code?: string; body?: unknown }) { super(message); this.status = init.status; this.code = init.code; this.body = init.body } } }))
import { ApiFetchError } from '@shared/api/apiFetch'
import { connectorsApi as api } from './api'
import { invokersApi } from '@entities/coreInvokers/api'
import CoreConnectorsPage from './CoreConnectorsPage'
import CoreConnectorDetailPage from './CoreConnectorDetailPage'
import { CreateConnectorDialog } from './CreateConnectorDialog'
import { ConnectorAccessDialog } from './ConnectorAccessDialog'
import type { AccessLevel, Connector } from './types'
const testResult = { status: 'not-tested' as const, testedAt: null, reason: null, statusCode: null, step: null, message: null }
const connector: Connector = { key: 'stable-key', name: 'CRM', description: 'Example', invoker: 'invoker', owner: 'owner', timeoutSeconds: 30, tlsCertificateCheck: true, proxy: { mode: 'inherit' }, values: { baseUrl: 'https://example.com', apiKey: '****' }, missing: [], addresses: ['https://example.com:443'], test: testResult, session: { status: 'none', expiresAt: null } }
const entry = (access: AccessLevel = 'admin') => ({ ...connector, access })
const config = { name: 'Invoker', config: [{ name: 'baseUrl', access: 'public', required: true }, { name: 'apiKey', access: 'protected' }, { name: 'internal', access: 'private' }], test: 'get', operations: [] }
const failure = (code: string, body = {}) => new ApiFetchError('', { status: code === 'revision-mismatch' ? 412 : 400, code, body })
const mountList = () => render(<MemoryRouter><CoreConnectorsPage /></MemoryRouter>)
const mountDetail = () => render(<MemoryRouter initialEntries={['/connectors/stable-key']}><Routes><Route path="/connectors/:key" element={<CoreConnectorDetailPage />} /></Routes></MemoryRouter>)
beforeEach(() => {
    vi.clearAllMocks(); auth.roles = ['ADMIN']
    vi.stubGlobal('ResizeObserver', class { observe() {} unobserve() {} disconnect() {} })
    Object.defineProperty(window, 'matchMedia', { configurable: true, value: vi.fn(() => ({ matches: false, addListener: vi.fn(), removeListener: vi.fn(), addEventListener: vi.fn(), removeEventListener: vi.fn() })) })
    vi.mocked(api.list).mockResolvedValue([entry()]); vi.mocked(api.read).mockResolvedValue({ value: connector, etag: '"3"' }); vi.mocked(api.patch).mockResolvedValue({ value: { ...connector, name: 'Renamed' }, etag: '"4"' }); vi.mocked(api.values).mockResolvedValue({ value: connector, etag: '"4"' }); vi.mocked(api.access).mockResolvedValue({ owner: 'owner', entries: [{ user: 'reader', level: 'execute' }, { everyone: true, level: 'view' }] }); vi.mocked(api.share).mockResolvedValue({ owner: 'owner', entries: [] }); vi.mocked(api.test).mockResolvedValue({ ...testResult, status: 'ok', statusCode: 200, steps: [{ id: 'get', kind: 'test', name: 'Get contacts', outcome: 'ok', statusCode: 200, durationMs: 42, reason: null, message: null }] })
    vi.mocked(invokersApi.list).mockResolvedValue([{ key: 'invoker', name: 'Invoker', description: null, tags: [], operations: 1, owner: 'owner', access: 'admin', icon: null }]); vi.mocked(invokersApi.read).mockResolvedValue({ value: config, etag: '"1"' })
})
describe('Connector list', () => {
    it('lists fields and stable key links and supports all for tenant admins', async () => {
        mountList(); expect(await screen.findByRole('link', { name: 'CRM' })).toHaveAttribute('href', '/connectors/stable-key'); expect(screen.getByText('Example')).toBeInTheDocument(); expect(api.list).toHaveBeenCalledWith(false); fireEvent.click(screen.getByRole('checkbox', { name: 'connectors.all' })); await waitFor(() => expect(api.list).toHaveBeenCalledWith(true))
    })
    it('hides all and mutation actions for ordinary viewers', async () => {
        auth.roles = ['USER']; vi.mocked(api.list).mockResolvedValue([entry('view')]); mountList(); await screen.findByRole('link', { name: 'CRM' }); expect(screen.queryByRole('checkbox', { name: 'connectors.all' })).not.toBeInTheDocument(); expect(screen.queryByRole('button', { name: 'connectors.delete' })).not.toBeInTheDocument(); expect(screen.queryByRole('button', { name: 'connectors.access' })).not.toBeInTheDocument()
    })
    it.each(['access-denied', 'connector-not-found'])('retains rows and shows bulk keys on %s', async code => {
        vi.mocked(api.list).mockResolvedValue([entry(), { ...entry(), key: 'second', name: 'Second' }]); vi.mocked(api.removeMany).mockRejectedValueOnce(failure(code, { keys: ['second'] })); mountList(); await screen.findByRole('link', { name: 'CRM' }); fireEvent.click(within(screen.getByRole('table')).getAllByRole('checkbox')[0]); fireEvent.click(screen.getByRole('button', { name: 'connectors.deleteSelected' })); const dialog = await screen.findByRole('dialog'); fireEvent.click(within(dialog).getByRole('button', { name: 'connectors.delete' })); expect(await within(dialog).findByText(`connectors.errors.${code}`)).toBeInTheDocument(); expect(api.removeMany).toHaveBeenCalledWith(['stable-key', 'second']); expect(within(dialog).getByText('second')).toBeInTheDocument(); expect(screen.getByRole('link', { name: 'CRM' })).toBeInTheDocument()
    })
    it('confirms single deletion and refreshes the list', async () => {
        mountList(); await screen.findByRole('link', { name: 'CRM' }); fireEvent.click(screen.getByRole('button', { name: 'connectors.delete' })); const dialog = await screen.findByRole('dialog'); expect(api.remove).not.toHaveBeenCalled(); fireEvent.click(within(dialog).getByRole('button', { name: 'connectors.delete' })); await waitFor(() => expect(api.remove).toHaveBeenCalledWith('stable-key'))
    })
})
describe('Connector details', () => {
    it('sends only changed metadata and advances the ETag after success', async () => {
        mountDetail(); const name = await screen.findByRole('textbox', { name: 'connectors.name' }); fireEvent.change(name, { target: { value: 'Renamed' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.save' })); await waitFor(() => expect(api.patch).toHaveBeenCalledWith('stable-key', { name: 'Renamed' }, '"3"')); await waitFor(() => expect(name).toHaveValue('Renamed')); fireEvent.change(name, { target: { value: 'Again' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.save' })); await waitFor(() => expect(api.patch).toHaveBeenLastCalledWith('stable-key', { name: 'Again' }, '"4"'))
    })
    it('keeps edits and blocks resubmission on revision mismatch', async () => {
        vi.mocked(api.patch).mockRejectedValueOnce(failure('revision-mismatch')); mountDetail(); const input = await screen.findByRole('textbox', { name: 'connectors.name' }); fireEvent.change(input, { target: { value: 'Draft' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.save' })); expect(await screen.findByText('connectors.conflict')).toBeInTheDocument(); expect(input).toHaveValue('Draft'); expect(screen.getByRole('button', { name: 'connectors.save' })).toBeDisabled()
    })
    it.each(['invalid-connector', 'connector-name-in-use'])('maps %s to the name field', async code => {
        vi.mocked(api.patch).mockRejectedValueOnce(failure(code, { errors: code === 'invalid-connector' ? [{ field: 'name', problem: 'outside-limits' }] : [] })); mountDetail(); const input = await screen.findByRole('textbox', { name: 'connectors.name' }); fireEvent.change(input, { target: { value: 'Draft' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.save' })); await waitFor(() => expect(input.closest('.ant-form-item')).toHaveClass('ant-form-item-has-error'))
    })
    it('shows public and protected items, hides private items, and keeps masks out of changes', async () => {
        mountDetail(); await screen.findByRole('textbox', { name: 'connectors.name' }); fireEvent.click(screen.getByRole('tab', { name: 'connectors.values' })); expect(await screen.findByLabelText('apiKey')).toHaveValue(''); expect(screen.queryByLabelText('internal')).not.toBeInTheDocument(); fireEvent.change(screen.getByRole('textbox', { name: 'baseUrl' }), { target: { value: 'https://new.example.com' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.save' })); await waitFor(() => expect(api.values).toHaveBeenCalledWith('stable-key', { values: { baseUrl: 'https://new.example.com' } }, '"3"'))
    })
    it('maps a protected-item error inline without losing its input', async () => {
        vi.mocked(api.values).mockRejectedValueOnce(failure('invalid-connector', { errors: [{ item: 'apiKey', problem: 'kept-credential' }] })); mountDetail(); await screen.findByRole('textbox', { name: 'connectors.name' }); fireEvent.click(screen.getByRole('tab', { name: 'connectors.values' })); const input = await screen.findByLabelText('apiKey'); fireEvent.change(input, { target: { value: 'new' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.save' })); await waitFor(() => expect(input.closest('.ant-form-item')).toHaveClass('ant-form-item-has-error')); expect(input).toHaveValue('new')
    })
    it.each(['view', 'execute', 'edit', 'delete', 'admin'] as const)('respects %s access', async access => {
        vi.mocked(api.list).mockResolvedValue([entry(access)]); mountDetail(); const name = await screen.findByRole('textbox', { name: 'connectors.name' }); if (['view', 'execute'].includes(access)) expect(name).toBeDisabled(); else expect(name).toBeEnabled(); expect(!!screen.queryByRole('button', { name: 'connectors.test' })).toBe(access !== 'view'); expect(!!screen.queryByRole('button', { name: 'connectors.access' })).toBe(access === 'admin')
    })
    it('disables tests when the loaded invoker has no test property', async () => {
        vi.mocked(invokersApi.read).mockResolvedValueOnce({ value: { name: 'No test' }, etag: '"1"' }); mountDetail(); await screen.findByRole('textbox', { name: 'connectors.name' }); await screen.findByText('connectors.errors.no-test-operation'); expect(screen.getByRole('button', { name: 'connectors.test' })).toBeDisabled()
    })
    it('reloads the invoker configuration together with the connector', async () => {
        mountDetail(); await screen.findByRole('textbox', { name: 'connectors.name' }); await waitFor(() => expect(invokersApi.read).toHaveBeenCalledOnce()); fireEvent.click(screen.getByRole('button', { name: 'connectors.reload' })); await waitFor(() => expect(invokersApi.read).toHaveBeenCalledTimes(2))
    })
    it('refreshes permissions when closing the ACL without dropping the draft', async () => {
        mountDetail(); const name = await screen.findByRole('textbox', { name: 'connectors.name' }); fireEvent.change(name, { target: { value: 'Unsaved' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.access' })); const dialog = await screen.findByRole('dialog'); await within(dialog).findByText('reader'); auth.roles = ['USER']; vi.mocked(api.list).mockResolvedValueOnce([entry('view')]); fireEvent.click(within(dialog).getAllByRole('button', { name: 'connectors.close' }).at(-1)!); await waitFor(() => expect(name).toBeDisabled()); expect(name).toHaveValue('Unsaved')
    })
    it('tests and displays individual steps and HTTP status', async () => {
        mountDetail(); await screen.findByRole('textbox', { name: 'connectors.name' }); fireEvent.click(screen.getByRole('button', { name: 'connectors.test' })); expect(await screen.findByText('Get contacts (test)')).toBeInTheDocument(); expect(api.test).toHaveBeenCalledWith('stable-key'); expect(screen.getByText('HTTP 200')).toBeInTheDocument()
    })
    it.each(['values-missing', 'new-address', 'no-test-operation'])('shows a clear test error for %s', async code => {
        vi.mocked(api.test).mockRejectedValueOnce(failure(code, { missing: ['apiKey'], address: 'https://new.example.com:443' })); mountDetail(); await screen.findByRole('textbox', { name: 'connectors.name' }); fireEvent.click(screen.getByRole('button', { name: 'connectors.test' })); expect((await screen.findAllByText(`connectors.errors.${code}`)).length).toBeGreaterThan(0); if (code === 'no-test-operation') expect(screen.getByRole('button', { name: /connectors.test$/ })).toBeDisabled()
    })
    it('still allows testing when the user cannot read the invoker', async () => {
        vi.mocked(invokersApi.read).mockRejectedValueOnce(failure('invoker-not-found')); vi.mocked(api.list).mockResolvedValue([entry('execute')]); mountDetail(); await screen.findByRole('textbox', { name: 'connectors.name' }); expect(screen.getByRole('button', { name: 'connectors.test' })).toBeEnabled(); fireEvent.click(screen.getByRole('tab', { name: 'connectors.values' })); expect(await screen.findByText('connectors.invokerUnavailable')).toBeInTheDocument()
    })
})
describe('Connector ACL', () => {
    it.each(['unknown-user', 'ambiguous-user', 'owner-access-entry'])('shows %s in the dialog', async code => {
        vi.mocked(api.share).mockRejectedValueOnce(failure(code)); render(<ConnectorAccessDialog connectorKey="key" onClose={vi.fn()} />); await screen.findByText('reader'); fireEvent.change(screen.getByRole('textbox'), { target: { value: 'missing' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.apply' })); expect(await screen.findByText(`connectors.errors.${code}`)).toBeInTheDocument(); expect(api.share).toHaveBeenCalledWith('key', { user: 'missing', level: 'view' })
    })
    it('prevents changing owner access', async () => {
        render(<ConnectorAccessDialog connectorKey="key" onClose={vi.fn()} />); await screen.findByText('reader'); fireEvent.change(screen.getByRole('textbox'), { target: { value: 'owner' } }); expect(screen.getByRole('button', { name: 'connectors.apply' })).toBeDisabled()
    })
})
describe('Connector creation', () => {
    const chooseInvoker = async () => {
        const select = screen.getByRole('combobox', { name: 'connectors.invoker' }); fireEvent.mouseDown(select); fireEvent.click(await screen.findByText('Invoker (owner)')); await screen.findByLabelText('apiKey')
    }
    it('creates from an invoker with only public/protected values and redirects by key', async () => {
        const created = vi.fn(); vi.mocked(api.create).mockResolvedValue({ value: connector, etag: '"1"' }); render(<CreateConnectorDialog onClose={vi.fn()} onCreated={created} onUncertain={vi.fn()} />); await chooseInvoker(); fireEvent.change(screen.getByRole('textbox', { name: 'connectors.name' }), { target: { value: 'New CRM' } }); fireEvent.change(screen.getByRole('textbox', { name: 'baseUrl' }), { target: { value: 'https://example.com' } }); fireEvent.change(screen.getByLabelText('apiKey'), { target: { value: 'new-secret' } }); expect(screen.queryByLabelText('internal')).not.toBeInTheDocument(); fireEvent.click(screen.getByRole('button', { name: 'connectors.create' })); await waitFor(() => expect(created).toHaveBeenCalledWith('stable-key')); expect(api.create).toHaveBeenCalledWith({ name: 'New CRM', description: null, invoker: 'invoker', timeoutSeconds: 30, tlsCertificateCheck: true, proxy: { mode: 'inherit' }, values: { baseUrl: 'https://example.com', apiKey: 'new-secret' } })
    })
    it('reloads the list and prevents duplicate creates after an uncertain failure', async () => {
        const uncertain = vi.fn(); vi.mocked(api.create).mockRejectedValueOnce(failure('make-failed')); render(<CreateConnectorDialog onClose={vi.fn()} onCreated={vi.fn()} onUncertain={uncertain} />); await chooseInvoker(); fireEvent.change(screen.getByRole('textbox', { name: 'connectors.name' }), { target: { value: 'New CRM' } }); fireEvent.click(screen.getByRole('button', { name: 'connectors.create' })); expect(await screen.findByText('connectors.uncertainCreate')).toBeInTheDocument(); expect(uncertain).toHaveBeenCalledOnce(); expect(screen.getByRole('button', { name: /connectors.create$/ })).toBeDisabled()
    })
    it('shows a failed invoker list without making a connector', async () => {
        vi.mocked(invokersApi.list).mockRejectedValueOnce(failure('access-denied')); render(<CreateConnectorDialog onClose={vi.fn()} onCreated={vi.fn()} onUncertain={vi.fn()} />); expect(await screen.findByText('connectors.errors.access-denied')).toBeInTheDocument(); expect(screen.getByRole('button', { name: 'connectors.create' })).toBeDisabled()
    })
})
