import { StrictMode } from 'react'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import type { ReactNode } from 'react'

const mocks = vi.hoisted(() => ({ raw: vi.fn(), save: vi.fn(), clear: vi.fn(), load: vi.fn(), dispatch: vi.fn(), notify: vi.fn(), support: vi.fn() }))
vi.mock('./session', () => ({ coreRaw: mocks.raw, saveCoreTokens: mocks.save, clearCoreSession: mocks.clear, requireCoreBrowserSupport: mocks.support }))
vi.mock('../strategies/CoreSessionStrategy', () => ({ loadCoreSession: mocks.load }))
vi.mock('@shared/lib/storeHooks', () => ({ useAppDispatch: () => mocks.dispatch }))
vi.mock('@shared/ui/feedback/notifyError', () => ({ notifyError: mocks.notify }))
vi.mock('../ui/PublicPageLayout', () => ({ PublicPageLayout: ({ children }: { children: ReactNode }) => <>{children}</> }))
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: translate }) }))
const translate = (key: string) => key
import { ApiFetchError } from '@shared/api/apiFetch'
import OidcCallback, { OidcProviders } from './Oidc'

function Destination() {
    const location = useLocation()
    return <div data-testid="destination">{location.pathname}{location.search}</div>
}
function callback() {
    return render(<StrictMode><MemoryRouter initialEntries={['/login/oidc']}><Routes>
        <Route path="/login/oidc" element={<OidcCallback />} />
        <Route path="*" element={<Destination />} />
    </Routes></MemoryRouter></StrictMode>)
}
beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    sessionStorage.clear()
    window.history.replaceState(null, '', '/login/oidc')
    mocks.load.mockResolvedValue({ accessToken: 'test-jwt', user: {}, normalizedUser: { roles: [], permissions: [] } })
})
afterEach(() => { cleanup(); sessionStorage.clear(); window.history.replaceState(null, '', '/') })

it('exchanges a single-use code once in StrictMode, removes the verifier before /me and returns to the protected destination', async () => {
    window.history.replaceState(null, '', '/login/oidc#code=success-test-code')
    sessionStorage.setItem('oc_oidc_verifier', 'v'.repeat(43))
    sessionStorage.setItem('oc_oidc_remember', 'false')
    sessionStorage.setItem('oc_oidc_return', JSON.stringify({ pathname: '/settings', search: '?test=1', hash: '' }))
    const tokens = { sessionJwt: 'test-jwt', refreshToken: 'test-refresh', sessionJwtExpiresAt: '2099-01-01T00:00:00Z', refreshTokenExpiresAt: '2099-01-02T00:00:00Z' }
    mocks.raw.mockResolvedValue(tokens)
    mocks.load.mockImplementation(async () => {
        expect(sessionStorage.getItem('oc_oidc_verifier')).toBeNull()
        return { accessToken: 'test-jwt', user: {}, normalizedUser: { roles: [], permissions: [] } }
    })
    callback()
    expect(await screen.findByTestId('destination')).toHaveTextContent('/settings?test=1')
    expect(mocks.raw).toHaveBeenCalledTimes(1)
    expect(mocks.raw).toHaveBeenCalledWith('/auth/login-code', 'success-test-code', 'POST', { loginVerifier: 'v'.repeat(43) })
    expect(mocks.save).toHaveBeenCalledWith(tokens, false)
    expect(window.location.hash).toBe('')
})

it.each(['unknown-provider', 'bad-request', 'idp-error', 'login-expired', 'invalid-id-token', 'user-locked', 'email-taken'])(
    'shows the translated OIDC error %s and removes the fragment', async code => {
        window.history.replaceState(null, '', '/login/oidc#error=' + code)
        sessionStorage.setItem('oc_oidc_verifier', 'v'.repeat(43))
        callback()
        expect(await screen.findByText('error:api.oidc.' + code)).toBeInTheDocument()
        expect(screen.getByTestId('oidc-back')).toHaveAttribute('href', '/login')
        expect(window.location.hash).toBe('')
        expect(sessionStorage.getItem('oc_oidc_verifier')).toBeNull()
        expect(mocks.raw).not.toHaveBeenCalled()
    })

it('clears a session ended during login-code exchange and preserves the return destination', async () => {
    window.history.replaceState(null, '', '/login/oidc#code=ended-test-code')
    sessionStorage.setItem('oc_oidc_verifier', 'v'.repeat(43))
    sessionStorage.setItem('oc_oidc_return', JSON.stringify({ pathname: '/settings' }))
    mocks.raw.mockRejectedValue(new ApiFetchError('Session ended', { status: 401 }))
    callback()
    expect(await screen.findByTestId('destination')).toHaveTextContent('/login')
    expect(mocks.clear).toHaveBeenCalled()
    expect(mocks.load).not.toHaveBeenCalled()
    expect(mocks.save).not.toHaveBeenCalled()
})

it.each(['empty', 'failed'])('hides providers when discovery is %s', async result => {
    if (result === 'failed') mocks.raw.mockRejectedValue(new TypeError('Failed to fetch'))
    else mocks.raw.mockResolvedValue([])
    render(<OidcProviders remember />)
    await waitFor(() => expect(mocks.raw).toHaveBeenCalledWith('/auth/oidc/providers'))
    expect(screen.queryByRole('button')).toBeNull()
    expect(mocks.notify).not.toHaveBeenCalled()
})

it('reports HTTPS requirements before starting an OIDC redirect', async () => {
    mocks.raw.mockResolvedValue([{ id: 'example', displayName: 'Example' }])
    mocks.support.mockImplementationOnce(() => { throw new ApiFetchError('Insecure context', { status: 0, code: 'secure-context-required' }) })
    render(<OidcProviders remember />)
    fireEvent.click(await screen.findByTestId('oidc-provider-example'))
    expect(mocks.notify).toHaveBeenCalledWith('error:api.login.secure-context-required')
    expect(sessionStorage.getItem('oc_oidc_verifier')).toBeNull()
})
