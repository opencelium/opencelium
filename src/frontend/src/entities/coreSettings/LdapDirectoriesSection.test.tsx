import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
const state = vi.hoisted(() => ({ roles: ['ADMIN'] as string[] }))
vi.mock('@features/auth/useAuth', () => ({ useAuth: () => ({ normalizedUser: { roles: state.roles } }) }))
vi.mock('@features/auth/core/session', () => ({ coreRequest: vi.fn() }))
vi.mock('@shared/ui/feedback/notifyError', () => ({ notifyError: vi.fn() }))
const translate = (key: string) => key
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: translate }) }))
import { coreRequest } from '@features/auth/core/session'
import { ApiFetchError } from '@shared/api/apiFetch'
import CoreSettingsPage from './CoreSettingsPage'
import { newLdapDirectory, prepareLdap } from './ldapSettings'
import type { LdapDirectory } from './ldapSettings'
const directory: LdapDirectory = { id: 'corp', 'server-urls': ['ldaps://directory.test:636'], 'bind-dn': 'cn=reader,dc=test', 'bind-password': '****', 'user-search-base': 'ou=people,dc=test', 'user-search-filter': '(uid={0})', 'username-attribute': 'uid', 'email-attribute': 'mail', 'plain-ldap': false, 'timeout-seconds': 5 }
const templates = { ldap: { directories: { 'max-items': 2 as number | null, fields: {
    id: { default: null, example: 'example-directory' },
    'server-urls': { default: null, example: ['ldaps://example.test:636'] },
    'bind-password': { default: null, example: null },
    'plain-ldap': { default: false, example: false },
    'timeout-seconds': { default: 7, example: 9 },
} } } }
const response = { broker: { host: 'localhost', port: 5672 }, oidc: { providers: [] }, ldap: { directories: [directory] } }
const path = (key: string, index = 0) => `ldap.directories[${index}].${key}`
const patchCalls = () => vi.mocked(coreRequest).mock.calls.filter(call => call[1] === 'PATCH')
beforeEach(() => {
    vi.stubGlobal('ResizeObserver', class { observe() {} unobserve() {} disconnect() {} })
    state.roles = ['ADMIN']
    Object.defineProperty(window, 'matchMedia', { configurable: true, value: vi.fn(() => ({ matches: false, addListener: vi.fn(), removeListener: vi.fn(), addEventListener: vi.fn(), removeEventListener: vi.fn() })) })
    vi.mocked(coreRequest).mockReset().mockImplementation(async url => url === '/settings/templates' ? templates : response)
})
afterEach(() => { cleanup(); vi.unstubAllGlobals() })
describe('LDAP settings', () => {
    it('loads grouped settings and templates without displaying the stored secret', async () => {
        render(<CoreSettingsPage />)
        expect(await screen.findByTestId(path('id'))).toHaveValue('corp')
        expect(screen.getByTestId(path('bind-password'))).toHaveValue('')
        expect(screen.getByTestId(path('bind-password'))).toHaveAttribute('type', 'password')
        expect(coreRequest).toHaveBeenCalledWith('/settings/templates')
    })
    it('uses template examples and defaults when adding an item', async () => {
        render(<CoreSettingsPage />)
        fireEvent.click(await screen.findByTestId('ldap-add'))
        expect(screen.getByTestId(path('id', 1))).toHaveAttribute('placeholder', 'example-directory')
        expect(screen.getByTestId(path('server-urls', 1))).toHaveAttribute('placeholder', 'ldaps://example.test:636')
        expect(screen.getByTestId(path('timeout-seconds', 1))).toHaveValue('7')
        expect(screen.getByTestId(path('timeout-seconds', 1))).toHaveAttribute('placeholder', '9')
        expect(screen.getByTestId('ldap-directory-0')).toHaveTextContent('settings.ldap.keepPassword')
        expect(screen.getByTestId('ldap-directory-1')).toHaveTextContent('settings.ldap.newPassword')
        expect(screen.getByTestId('ldap-directory-1')).not.toHaveTextContent('settings.ldap.keepPassword')
    })
    it('disables adding at the template maximum and shows the limit', async () => {
        render(<CoreSettingsPage />)
        expect(await screen.findByTestId('ldap-add')).toBeEnabled()
        expect(screen.queryByTestId('ldap-limit')).not.toBeInTheDocument()
        fireEvent.click(screen.getByTestId('ldap-add'))
        expect(screen.getByTestId('ldap-add')).toBeDisabled()
        expect(screen.getByTestId('ldap-limit')).toHaveTextContent('settings.ldap.limitReached')
        fireEvent.click(screen.getByTestId('ldap-directory-1-remove'))
        expect(screen.getByTestId('ldap-add')).toBeEnabled()
    })
    it('does not limit adding when the template has no maximum', async () => {
        vi.mocked(coreRequest).mockImplementation(async url => url === '/settings/templates'
            ? { ldap: { directories: { ...templates.ldap.directories, 'max-items': null } } } : response)
        render(<CoreSettingsPage />)
        for (let i = 0; i < 3; i++) fireEvent.click(await screen.findByTestId('ldap-add'))
        expect(screen.getByTestId('ldap-add')).toBeEnabled()
        expect(screen.queryByTestId('ldap-limit')).not.toBeInTheDocument()
    })
    it('refuses to save more directories than the maximum without a request', async () => {
        vi.mocked(coreRequest).mockImplementation(async url => url === '/settings/templates' ? templates
            : { ...response, ldap: { directories: [directory, { ...directory, id: 'second' }, { ...directory, id: 'third' }] } })
        render(<CoreSettingsPage />)
        expect(await screen.findByTestId('ldap-add')).toBeDisabled()
        fireEvent.change(screen.getByTestId(path('bind-dn')), { target: { value: 'cn=edited,dc=test' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByTestId('ldap-error')).toHaveTextContent('settings.ldap.limitReached')
        expect(patchCalls()).toHaveLength(0)
    })
    it('keeps the stored password by omitting it from the nested patch', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId(path('bind-dn')), { target: { value: 'cn=new,dc=test' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()).toHaveLength(1))
        const saved = patchCalls()[0]?.[2] as typeof response
        expect(saved.ldap.directories[0]).toMatchObject({ id: 'corp', 'bind-dn': 'cn=new,dc=test' })
        expect(Object.hasOwn(saved.ldap.directories[0]!, 'bind-password')).toBe(false)
        expect(Object.keys(saved)).toEqual(['ldap'])
    })
    it('adds and saves a complete new directory', async () => {
        render(<CoreSettingsPage />)
        fireEvent.click(await screen.findByTestId('ldap-add'))
        for (const [key, value] of Object.entries(directory)) {
            if (key === 'plain-ldap' || key === 'timeout-seconds') continue
            fireEvent.change(screen.getByTestId(path(key, 1)), { target: { value: key === 'id' ? 'other' : key === 'bind-password' ? 'test-secret' : Array.isArray(value) ? value.join('\n') : value } })
        }
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()).toHaveLength(1))
        expect((patchCalls()[0]?.[2] as typeof response).ldap.directories).toHaveLength(2)
    })
    it('blocks the mask and requires a password after changing server URLs', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId(path('bind-password')), { target: { value: '****' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.masked')).toBeInTheDocument()
        fireEvent.change(screen.getByTestId(path('bind-password')), { target: { value: '' } })
        fireEvent.change(screen.getByTestId(path('server-urls')), { target: { value: 'ldaps://other.test' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.ldap.passwordRequired')).toBeInTheDocument()
        expect(patchCalls()).toHaveLength(0)
        fireEvent.change(screen.getByTestId(path('bind-password')), { target: { value: 'replacement-secret' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()).toHaveLength(1))
    })
    it('warns about unencrypted URLs and the plain LDAP option', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId(path('server-urls')), { target: { value: 'ldap://directory.test' } })
        expect(screen.getByTestId('ldap-directory-0-warning')).toBeInTheDocument()
        fireEvent.change(screen.getByTestId(path('server-urls')), { target: { value: 'ldaps://directory.test' } })
        expect(screen.queryByTestId('ldap-directory-0-warning')).not.toBeInTheDocument()
        fireEvent.click(screen.getByTestId(path('plain-ldap')))
        expect(screen.getByTestId('ldap-directory-0-warning')).toBeInTheDocument()
    })
    it.each(['ldap-bind-refused', 'no-ldap-server'])('shows %s on the directory without losing edits', async problem => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId(path('bind-dn')), { target: { value: 'cn=edited,dc=test' } })
        vi.mocked(coreRequest).mockRejectedValueOnce(new ApiFetchError('invalid', { status: 400, code: 'invalid-settings', body: { errors: [{ key: 'ldap.directories', problem }] } }))
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByTestId('ldap-directory-0-error')).toHaveTextContent(problem === 'ldap-bind-refused' ? 'settings.ldap.bindRefused' : 'settings.ldap.noServer')
        expect(screen.getByTestId(path('bind-dn'))).toHaveValue('cn=edited,dc=test')
        expect(vi.mocked(coreRequest).mock.calls.filter(call => call[0] === '/settings' && !call[1])).toHaveLength(1)
    })
    it('maps dotted backend errors to the matching field', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId(path('bind-dn')), { target: { value: 'cn=edited,dc=test' } })
        vi.mocked(coreRequest).mockRejectedValueOnce(new ApiFetchError('invalid', { status: 400, code: 'invalid-settings', body: { errors: [{ key: 'ldap.directories.0.bind-dn', problem: 'invalid-value' }] } }))
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.invalidValue')).toBeInTheDocument()
    })
    it('validates visible inputs before making a request', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId(path('server-urls')), { target: { value: 'https://invalid.test' } })
        fireEvent.change(screen.getByTestId(path('user-search-filter')), { target: { value: '(uid=someone)' } })
        fireEvent.change(screen.getByTestId(path('timeout-seconds')), { target: { value: '' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.ldap.invalidUrl')).toBeInTheDocument()
        expect(screen.getByText('settings.ldap.invalidFilter')).toBeInTheDocument()
        expect(screen.getByText('settings.ldap.invalidTimeout')).toBeInTheDocument()
        expect(patchCalls()).toHaveLength(0)
    })
    it('saves broker edits using the grouped contract without sending LDAP secrets', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId('broker.port'), { target: { value: '6000' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()[0]?.[2]).toEqual({ broker: { port: 6000 } }))
    })
    it('removes items and resets with nested null', async () => {
        render(<CoreSettingsPage />)
        fireEvent.click(await screen.findByTestId('ldap-directory-0-remove'))
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()[0]?.[2]).toEqual({ ldap: { directories: [] } }))
        await screen.findByTestId(path('id'))
        fireEvent.click(screen.getByTestId('ldap-reset'))
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()[1]?.[2]).toEqual({ ldap: { directories: null } }))
    })
    it('does not show or load LDAP for non-admins', () => {
        state.roles = []
        render(<CoreSettingsPage />)
        expect(screen.queryByTestId('ldap-directories')).not.toBeInTheDocument()
        expect(coreRequest).not.toHaveBeenCalled()
    })
    it('hides LDAP when cloud installation settings are refused', async () => {
        vi.mocked(coreRequest).mockRejectedValue(new ApiFetchError('Forbidden', { status: 403 }))
        render(<CoreSettingsPage />)
        await screen.findByTestId('settings-access-denied')
        expect(screen.queryByTestId('ldap-directories')).not.toBeInTheDocument()
    })
    it.each(['offline', 'forbidden'])('keeps broker and OIDC editable when templates fail (%s)', async failure => {
        const provider = { id: 'example', 'display-name': 'Example', 'issuer-url': 'https://example.test', 'client-id': 'client', 'email-link': false }
        vi.mocked(coreRequest).mockImplementation(async url => {
            if (url === '/settings/templates') throw failure === 'forbidden' ? new ApiFetchError('Forbidden', { status: 403 }) : new Error('Offline')
            return { ...response, oidc: { providers: [provider] } }
        })
        render(<CoreSettingsPage />)
        expect(await screen.findByTestId('ldap-templates-error')).toHaveTextContent('settings.ldap.templatesFailed')
        expect(screen.queryByTestId('settings-load-error')).not.toBeInTheDocument()
        expect(screen.queryByTestId('ldap-directories')).not.toBeInTheDocument()
        fireEvent.change(screen.getByTestId('broker.port'), { target: { value: '6000' } })
        fireEvent.change(screen.getByTestId('oidc.providers[0].display-name'), { target: { value: 'Renamed' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()[0]?.[2]).toEqual({ broker: { port: 6000 }, oidc: { providers: [{ ...provider, 'display-name': 'Renamed' }] } }))
        await waitFor(() => expect(screen.getByTestId('settings-save')).toBeDisabled())
        expect(screen.getByTestId('core-settings')).toBeInTheDocument()
    })
    it('does not treat an ended session as an optional templates failure', async () => {
        vi.mocked(coreRequest).mockImplementation(async url => {
            if (url === '/settings/templates') throw new ApiFetchError('Session ended', { status: 401 })
            return response
        })
        render(<CoreSettingsPage />)
        expect(await screen.findByTestId('settings-load-error')).toBeInTheDocument()
        expect(screen.queryByTestId('ldap-templates-error')).not.toBeInTheDocument()
    })
    it('filters blank URL lines in the saved request without requiring a new password', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId(path('server-urls')), { target: { value: 'ldaps://directory.test:636\n\n  \n' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()).toHaveLength(1))
        const saved = (patchCalls()[0]?.[2] as typeof response).ldap.directories[0]!
        expect(saved['server-urls']).toEqual(directory['server-urls'])
        expect(Object.hasOwn(saved, 'bind-password')).toBe(false)
    })
    it('reports plain LDAP policy on the URL field before sending', async () => {
        render(<CoreSettingsPage />)
        fireEvent.change(await screen.findByTestId(path('server-urls')), { target: { value: 'ldap://directory.test' } })
        fireEvent.change(screen.getByTestId(path('bind-password')), { target: { value: 'test-secret' } })
        fireEvent.click(screen.getByTestId('settings-save'))
        expect(await screen.findByText('settings.ldap.plainLdapRequired')).toBeInTheDocument()
        expect(patchCalls()).toHaveLength(0)
        fireEvent.click(screen.getByTestId(path('plain-ldap')))
        fireEvent.click(screen.getByTestId('settings-save'))
        await waitFor(() => expect(patchCalls()).toHaveLength(1))
    })
})
describe('LDAP validation', () => {
    it.each([false, true])('rejects mixed protocols even when plain LDAP is allowed=%s', allowed => {
        const item = { ...directory, 'bind-password': 'test-secret', 'server-urls': ['ldap://one.test', 'ldaps://two.test'], 'plain-ldap': allowed }
        expect(prepareLdap([item], [directory], null, translate).errors[path('server-urls')]).toBe('settings.ldap.mixedProtocols')
    })
    it.each([false, true])('requires permission for plain LDAP (allowed=%s)', allowed => {
        const item = { ...directory, 'bind-password': 'test-secret', 'server-urls': ['ldap://one.test'], 'plain-ldap': allowed }
        const result = prepareLdap([item], [directory], null, translate)
        expect(result.errors[path('server-urls')]).toBe(allowed ? undefined : 'settings.ldap.plainLdapRequired')
    })
    it.each([
        ['ldaps://one.test'],
        ['ldaps://two.test', 'ldaps://one.test'],
        ['ldaps://one.test', '', '  ', 'ldaps://two.test', ''],
    ])('preserves the password for URL removal, reordering or blank lines: %j', (...urls: string[]) => {
        const original = { ...directory, 'server-urls': ['ldaps://one.test', 'ldaps://two.test'] }
        const result = prepareLdap([{ ...original, 'server-urls': urls, 'bind-password': '' }], [original], null, translate)
        expect(result.errors).toEqual({})
        expect(result.value[0]?.['server-urls']).toEqual(urls.filter(url => url.trim()))
        expect(result.value[0]).not.toHaveProperty('bind-password')
    })
    it('requires a password when adding a URL but accepts it once supplied', () => {
        const item = { ...directory, 'server-urls': [...directory['server-urls'], 'ldaps://new.test'], 'bind-password': '' }
        expect(prepareLdap([item], [directory], null, translate).errors[path('bind-password')]).toBe('settings.ldap.passwordRequired')
        expect(prepareLdap([{ ...item, 'bind-password': 'test-secret' }], [directory], null, translate).errors).toEqual({})
    })
    it('rejects URL lists containing only blank lines', () => {
        expect(prepareLdap([{ ...directory, 'server-urls': ['', '  '], 'bind-password': '' }], [directory], null, translate).errors[path('server-urls')]).toBe('settings.ldap.invalidUrl')
    })
    it.each([
        ['server-urls', ['https://directory.test']], ['server-urls', []], ['server-urls', ['ldap://']],
        ['user-search-filter', '(uid=admin)'], ['timeout-seconds', 0], ['timeout-seconds', 31], ['timeout-seconds', 1.5], ['timeout-seconds', null],
        ['id', ''], ['id', 'a'.repeat(41)], ['username-attribute', 'a'.repeat(256)], ['bind-dn', ''],
    ])('rejects invalid %s (%j)', (key, value) => {
        const result = prepareLdap([{ ...directory, 'bind-password': '', [key]: value }], [directory], 5, translate)
        expect(result.errors[path(key as string)]).toBeTruthy()
    })
    it('rejects duplicate IDs and new items without passwords', () => {
        expect(prepareLdap([directory, directory], [directory], 5, translate).errors[path('id', 1)]).toBe('settings.ldap.uniqueId')
        expect(prepareLdap([{ ...directory, id: 'new', 'bind-password': '' }], [directory], 5, translate).errors[path('bind-password')]).toBe('settings.ldap.passwordRequired')
    })
    it('rejects more directories than the maximum and passes the maximum to the message', () => {
        const spy = vi.fn((key: string) => key)
        const two = [directory, { ...directory, id: 'second' }]
        expect(prepareLdap(two, two, 1, spy).errors['ldap.directories']).toBe('settings.ldap.limitReached')
        expect(spy).toHaveBeenCalledWith('settings.ldap.limitReached', { max: 1 })
        expect(prepareLdap(two, two, 2, translate).errors['ldap.directories']).toBeUndefined()
        expect(prepareLdap(two, two, null, translate).errors['ldap.directories']).toBeUndefined()
    })
    it('does not use examples as values or copy secret defaults', () => {
        const created = newLdapDirectory(templates.ldap.directories)
        expect(created.id).toBe('')
        expect(created['bind-password']).toBeUndefined()
        expect(created['timeout-seconds']).toBe(7)
        expect(Object.hasOwn(created, 'max-items')).toBe(false)
        expect(Object.hasOwn(created, 'fields')).toBe(false)
    })
})
