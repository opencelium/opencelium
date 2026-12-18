import { fireEvent, render, screen, waitFor, cleanup } from '@testing-library/react'
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest'
const authState = vi.hoisted(() => ({ roles: ['ADMIN'] as string[] }))
vi.mock('@features/auth/useAuth', () => ({ useAuth: () => ({ normalizedUser: { roles: authState.roles } }) }))
vi.mock('@features/auth/core/session', () => ({ coreRequest: vi.fn() }))
vi.mock('@shared/ui/feedback/notifyError', () => ({ notifyError: vi.fn() }))
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: translate }) }))
const translate = (key: string) => key
vi.mock('@shared/api/apiFetch', () => ({ ApiFetchError: class extends Error { status: number; code?: string; body?: unknown; constructor(message: string, init: { status: number; code?: string; body?: unknown }) { super(message); this.status = init.status; this.code = init.code; this.body = init.body } } }))
import { coreRequest } from '@features/auth/core/session'
import { ApiFetchError } from '@shared/api/apiFetch'
import CoreSettingsPage from './CoreSettingsPage'
const settings = {
    'broker.host': { value: 'localhost', default: true },
    'broker.port': { value: 5672, default: true },
    'broker.virtual-host': { value: '/', default: true },
    'broker.username': { value: 'guest', default: true },
    'broker.password': { value: '****', default: false },
    'oidc.providers': { value: [{ id: 'example', 'display-name': 'Example', 'issuer-url': 'https://example.test', 'client-id': 'client', 'client-secret': '****', 'email-link': false }], default: false },
}
beforeEach(() => {
    authState.roles = ['ADMIN']
    Object.defineProperty(window, 'matchMedia', { configurable: true, value: vi.fn(() => ({ matches: false, addListener: vi.fn(), removeListener: vi.fn(), addEventListener: vi.fn(), removeEventListener: vi.fn() })) })
    vi.mocked(coreRequest).mockReset().mockResolvedValue(settings) })
afterEach(cleanup)
describe('Core settings', () => {
    it('sends only changed broker keys without replaying the masked password', async () => {
        render(<CoreSettingsPage />)
        const port = await screen.findByTestId('broker.port')
        fireEvent.change(port, { target: { value: '6000' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(coreRequest).toHaveBeenCalledWith('/settings', 'PATCH', { 'broker.port': 6000 }))
    })
    it('omits an unchanged provider secret', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId('oidc.providers[0].display-name'), { target: { value: 'Renamed' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(coreRequest).toHaveBeenCalledWith('/settings', 'PATCH', { 'oidc.providers': [expect.not.objectContaining({ 'client-secret': expect.anything() })] }))
    })
    it('requires the secret again after changing an issuer', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId('oidc.providers[0].issuer-url'), { target: { value: 'https://other.test' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.secretRequired')).toBeInTheDocument()
        expect(vi.mocked(coreRequest).mock.calls.every(call => call[1] !== 'PATCH')).toBe(true)
    })
    it('saves a changed issuer when a replacement secret is supplied', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId('oidc.providers[0].issuer-url'), { target: { value: 'https://other.test' } })
        fireEvent.change(screen.getByTestId('oidc.providers[0].client-secret'), { target: { value: 'test-only-secret' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(coreRequest).toHaveBeenCalledWith('/settings', 'PATCH', {
            'oidc.providers': [expect.objectContaining({ 'issuer-url': 'https://other.test', 'client-secret': 'test-only-secret' })],
        }))
    })
    it('sends null when a setting is reset', async () => {
        render(<CoreSettingsPage />)
        fireEvent.click(await screen.findByTestId('broker.port-reset'))
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(coreRequest).toHaveBeenCalledWith('/settings', 'PATCH', { 'broker.port': null }))
    })
    it('rejects the masked provider secret without submitting it', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId('oidc.providers[0].client-secret'), { target: { value: '****' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.masked')).toBeInTheDocument()
        expect(vi.mocked(coreRequest).mock.calls.every(call => call[1] !== 'PATCH')).toBe(true)
    })
    it('translates discovery failures on the provider list', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId('oidc.providers[0].issuer-url'), { target: { value: 'https://other.test' } })
        fireEvent.change(screen.getByTestId('oidc.providers[0].client-secret'), { target: { value: 'test-only-secret' } })
        vi.mocked(coreRequest).mockRejectedValueOnce(new ApiFetchError('invalid', { status: 400, code: 'invalid-settings', body: { errors: [{ key: 'oidc.providers', problem: 'no-discovery-document' }] } }))
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.discoveryFailed')).toBeInTheDocument()
    })
    it('shows the OIDC template examples as placeholders and adds providers with the template defaults', async () => {
        const fields = {
            id: { default: null, example: 'keycloak' },
            'display-name': { default: null, example: 'Keycloak' },
            'issuer-url': { default: null, example: 'https://login.example.com/realms/main' },
            'client-id': { default: null, example: 'opencelium' },
            'client-secret': { default: 'never-prefilled', example: null },
            'email-link': { default: true, example: false },
        }
        vi.mocked(coreRequest).mockImplementation(async url => url === '/settings/templates' ? { oidc: { providers: { 'max-items': null, fields } } } : settings)
        render(<CoreSettingsPage />)
        expect(await screen.findByTestId('oidc.providers[0].id')).toHaveAttribute('placeholder', 'keycloak')
        expect(screen.getByTestId('oidc.providers[0].display-name')).toHaveAttribute('placeholder', 'Keycloak')
        expect(screen.getByTestId('oidc.providers[0].issuer-url')).toHaveAttribute('placeholder', 'https://login.example.com/realms/main')
        expect(screen.getByTestId('oidc.providers[0].client-id')).toHaveAttribute('placeholder', 'opencelium')
        expect(screen.getByTestId('oidc.providers[0].client-secret')).not.toHaveAttribute('placeholder')
        fireEvent.click(screen.getByTestId('provider-add'))
        expect(screen.getByTestId('oidc.providers[1].id')).toHaveValue('')
        expect(screen.getByTestId('oidc.providers[1].client-secret')).toHaveValue('')
        expect(screen.getByTestId('provider-1-email-link')).toBeChecked()
    })
    it('keeps OIDC providers editable without a warning when the templates cannot be loaded', async () => {
        vi.mocked(coreRequest).mockImplementation(async url => { if (url === '/settings/templates') throw new Error('Offline'); return settings })
        render(<CoreSettingsPage />)
        expect(await screen.findByTestId('oidc.providers[0].id')).not.toHaveAttribute('placeholder')
        expect(screen.queryByTestId('ldap-templates-error')).not.toBeInTheDocument()
        fireEvent.click(screen.getByTestId('provider-add'))
        expect(screen.getByTestId('provider-1-email-link')).not.toBeChecked()
    })
    it('shows backend validation on the named field', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId('broker.port'), { target: { value: '0' } })
        vi.mocked(coreRequest).mockRejectedValueOnce(new ApiFetchError('invalid', { status: 400, code: 'invalid-settings', body: { errors: [{ key: 'broker.port', problem: 'invalid-value' }] } }))
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.invalidPort')).toBeInTheDocument()
    })
})

it('denies a Core user without ADMIN without loading settings', () => {
    authState.roles = []
    render(<CoreSettingsPage />)
    expect(screen.getByTestId('settings-access-denied')).toBeInTheDocument()
    expect(coreRequest).not.toHaveBeenCalled()
})
it('shows access denied for a backend 403', async () => {
    vi.mocked(coreRequest).mockRejectedValueOnce(new ApiFetchError('Forbidden', { status: 403 }))
    render(<CoreSettingsPage />)
    expect(await screen.findByTestId('settings-access-denied')).toBeInTheDocument()
})

it('does not reset the port when its input is cleared', async () => {
    render(<CoreSettingsPage />)
    fireEvent.change(await screen.findByTestId('broker.port'), { target: { value: '' } })
    fireEvent.click(screen.getByTestId('settings-save'))
    expect(await screen.findByText('settings.invalidPort')).toBeInTheDocument()
    expect(vi.mocked(coreRequest).mock.calls.every(call => call[1] !== 'PATCH')).toBe(true)
})
it('shows a load error instead of an endless spinner', async () => {
    vi.mocked(coreRequest).mockRejectedValue(new Error('Offline'))
    render(<CoreSettingsPage />)
    expect(await screen.findByTestId('settings-load-error')).toHaveTextContent('settings.failed')
    expect(screen.queryByTestId('settings-loading')).not.toBeInTheDocument()
})
