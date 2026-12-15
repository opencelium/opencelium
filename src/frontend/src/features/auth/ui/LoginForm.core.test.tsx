import { useState } from 'react'
import type { ReactNode, HTMLAttributes, InputHTMLAttributes, ButtonHTMLAttributes } from 'react'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { runtimeConfig } from '@shared/config/runtimeConfig'
import { ApiFetchError } from '@shared/api/apiFetch'
import { SessionHydrationError } from '@features/auth/strategies/PasswordStrategy'
import LoginPage from '@pages/LoginPage'

const mocks = vi.hoisted(() => ({ auth: vi.fn(), login: vi.fn(), verify: vi.fn(), dispatch: vi.fn() }))
vi.mock('@features/auth/useAuth', () => ({ useAuth: mocks.auth }))
vi.mock('@shared/lib/storeHooks', () => ({ useAppDispatch: () => mocks.dispatch, useAppSelector: () => false }))
vi.mock('@app/router/isRegisteredPath', () => ({ isRegisteredPath: (path: string) => path === '/settings' }))
vi.mock('@features/auth/core/Oidc', () => ({ OidcProviders: () => null }))
vi.mock('@features/auth/ui/TotpLoginDialog', () => ({ TotpLoginDialog: () => null }))
vi.mock('@features/auth/ui/PublicPageLayout', () => ({ PublicPageLayout: ({ children }: { children: ReactNode }) => <>{children}</> }))
vi.mock('@shared/i18n/hooks/useI18n', () => ({ useI18n: () => ({ t: (key: string) => key }) }))
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: (key: string) => key }) }))
vi.mock('@shared/form/FormConstraintsContext.tsx', () => ({ FormConstraintsProvider: ({ children }: { children: ReactNode }) => <>{children}</> }))
vi.mock('@shared/ui/primitives/Card', () => ({ Card: ({ children, ...props }: HTMLAttributes<HTMLDivElement>) => <div {...props}>{children}</div> }))
vi.mock('@shared/ui/primitives/Typography', () => ({ Typography: ({ children }: { children: ReactNode }) => <span>{children}</span> }))
vi.mock('@shared/ui/primitives/Input', () => ({ Input: ({ testId, error: _error, ...props }: InputHTMLAttributes<HTMLInputElement> & { testId: string; error?: boolean }) => { void _error; return <input {...props} data-testid={testId} /> } }))
vi.mock('@shared/ui/primitives/Button', () => ({ Button: ({ testId, htmlType, type: _type, loading, ...props }: Omit<ButtonHTMLAttributes<HTMLButtonElement>, 'type'> & { testId: string; htmlType?: 'button' | 'submit' | 'reset'; type?: string; loading?: boolean }) => { void _type; return <button {...props} type={htmlType ?? 'button'} disabled={props.disabled || loading} data-testid={testId} /> } }))

function Destination() {
    const location = useLocation()
    return <div data-testid="destination">{location.pathname}{location.search}{location.hash}</div>
}
function App() {
    const [authenticated, setAuthenticated] = useState(false)
    mocks.auth.mockReturnValue({ isAuthenticated: authenticated, login: mocks.login, validateTotp: async (input: unknown) => { await mocks.verify(input); setAuthenticated(true) } })
    return <MemoryRouter initialEntries={[{ pathname: '/login', state: { from: { pathname: '/settings', search: '?source=totp', hash: '#broker' } } }]}>
        <Routes><Route path="/login" element={<LoginPage />} /><Route path="*" element={<Destination />} /></Routes>
    </MemoryRouter>
}
async function begin(remember = true) {
    render(<App />)
    fireEvent.change(screen.getByTestId('login-email'), { target: { value: 'admin' } })
    fireEvent.change(screen.getByTestId('login-password'), { target: { value: 'password' } })
    if (!remember) fireEvent.click(screen.getByTestId('login-remember'))
    fireEvent.click(screen.getByTestId('login-submit'))
    await screen.findByTestId('core-totp-code')
}
function submit(code = '012345') {
    fireEvent.change(screen.getByTestId('core-totp-code'), { target: { value: code } })
    fireEvent.submit(screen.getByTestId('core-totp-form'))
}
beforeEach(() => {
    runtimeConfig.authBackend = 'core'
    localStorage.clear(); sessionStorage.clear()
    mocks.login.mockReset().mockResolvedValue({ status: 'totp-required', challenge: { mode: 'verify', sessionId: 'memory-only-challenge' } })
    mocks.verify.mockReset().mockResolvedValue(undefined)
    mocks.dispatch.mockClear()
})
afterEach(() => { cleanup(); runtimeConfig.authBackend = 'legacy' })

describe('Core two-step login', () => {
    it.each([false, true])('returns focus to the code input after each wrong-code response (recovery=%s)', async recovery => {
        const interaction = userEvent.setup()
        mocks.verify.mockRejectedValue(new ApiFetchError('Wrong code', { status: 401, code: 'invalid-totp-code' }))
        await begin()
        if (recovery) await interaction.click(screen.getByTestId('core-totp-recovery'))
        await interaction.type(screen.getByTestId('core-totp-code'), recovery ? '0123456789' : '012345')
        for (let attempt = 1; attempt <= 2; attempt++) {
            await interaction.click(screen.getByTestId('core-totp-submit'))
            await waitFor(() => expect(mocks.verify).toHaveBeenCalledTimes(attempt))
            expect(screen.getByTestId('core-totp-error')).toHaveTextContent('coreTotp.errors.invalid-totp-code')
            expect(screen.getByTestId('core-totp-code')).toBeEnabled()
            expect(screen.getByTestId('core-totp-code')).toHaveFocus()
        }
    })
    it('pastes a spaced authenticator code without truncating it', async () => {
        const interaction = userEvent.setup()
        await begin()
        await interaction.click(screen.getByTestId('core-totp-code'))
        await interaction.paste('123 456')
        expect(screen.getByTestId('core-totp-code')).toHaveValue('123 456')
        fireEvent.submit(screen.getByTestId('core-totp-form'))
        await screen.findByTestId('destination')
        expect(mocks.verify).toHaveBeenCalledWith(expect.objectContaining({ code: '123456' }))
    })
    it('shows the code step instead of the password form without persisting the challenge', async () => {
        await begin()
        expect(screen.queryByTestId('login-password')).not.toBeInTheDocument()
        expect(screen.getByTestId('core-totp-recovery')).toHaveTextContent('coreTotp.useRecovery')
        expect(mocks.verify).not.toHaveBeenCalled()
        expect(Object.values(localStorage)).toEqual([])
        expect(Object.values(sessionStorage)).toEqual([])
    })
    it('starts a session and redirects to the original page with the remember choice', async () => {
        await begin(false)
        submit()
        expect(await screen.findByTestId('destination')).toHaveTextContent('/settings?source=totp#broker')
        expect(mocks.verify).toHaveBeenCalledWith({ sessionId: 'memory-only-challenge', code: '012345', remember: false })
    })
    it('shows an invalid-code error inline and allows a successful retry', async () => {
        mocks.verify.mockRejectedValueOnce(new ApiFetchError('Wrong code', { status: 401, code: 'invalid-totp-code' }))
        await begin()
        submit()
        expect(await screen.findByTestId('core-totp-error')).toHaveTextContent('coreTotp.errors.invalid-totp-code')
        expect(screen.getByTestId('core-totp-submit')).not.toBeDisabled()
        submit('654321')
        await screen.findByTestId('destination')
        expect(mocks.verify).toHaveBeenCalledTimes(2)
    })
    it('discards an expired challenge and returns to the password step with a message', async () => {
        mocks.verify.mockRejectedValueOnce(new ApiFetchError('Expired', { status: 401, code: 'totp-challenge-ended' }))
        await begin()
        submit()
        expect(await screen.findByTestId('core-totp-expired')).toHaveTextContent('coreTotp.errors.ended')
        const form = screen.getByTestId('login-password').closest('form')!
        expect(form).toContainElement(screen.getByTestId('core-totp-expired'))
        expect(form.parentElement).toHaveStyle({ width: '400px' })
        expect(screen.getByTestId('login-password')).toHaveValue('')
        expect(screen.queryByTestId('core-totp-code')).not.toBeInTheDocument()
    })
    it.each([[429, 'totp-blocked'], [403, 'user-locked'], [409, 'totp-not-available']] as const)('prevents more submits after %s %s', async (status, code) => {
        mocks.verify.mockRejectedValueOnce(new ApiFetchError('Rejected', { status, code }))
        await begin()
        submit()
        expect(await screen.findByTestId('core-totp-error')).toHaveTextContent(`coreTotp.errors.${code}`)
        expect(screen.getByTestId('core-totp-submit')).toBeDisabled()
        fireEvent.submit(screen.getByTestId('core-totp-form'))
        expect(mocks.verify).toHaveBeenCalledTimes(1)
        fireEvent.click(screen.getByTestId('core-totp-back'))
        expect(screen.getByTestId('login-password')).toBeInTheDocument()
    })
    it.each(['0123456789', '01234 56789', '01234-56789', ' 01234 - 56789 '])('accepts recovery code %s and uses the same challenge', async code => {
        await begin()
        fireEvent.click(screen.getByTestId('core-totp-recovery'))
        expect(screen.getByLabelText('coreTotp.recoveryLabel')).toHaveAttribute('inputmode', 'numeric')
        submit(code)
        await screen.findByTestId('destination')
        expect(mocks.verify).toHaveBeenCalledWith({ sessionId: 'memory-only-challenge', code: '0123456789', remember: true })
    })
    it.each(['', '123456', '012345678', '01234567890', 'ABCD-EFGH-1234', '01234.56789'])('rejects malformed recovery code %s without consuming an attempt', async code => {
        await begin()
        fireEvent.click(screen.getByTestId('core-totp-recovery'))
        submit(code)
        expect(await screen.findByTestId('core-totp-error')).toHaveTextContent('coreTotp.errors.requiredRecovery')
        expect(mocks.verify).not.toHaveBeenCalled()
    })
    it.each(['123 456', ' 123\u00a0456 ', '1 2 3 4 5 6'])('normalizes whitespace in TOTP code %s', async code => {
        await begin()
        expect(screen.getByTestId('core-totp-code')).not.toHaveAttribute('maxlength')
        submit(code)
        await screen.findByTestId('destination')
        expect(mocks.verify).toHaveBeenCalledWith(expect.objectContaining({ code: '123456' }))
    })
    it('requires exactly six digits in authenticator mode', async () => {
        await begin()
        submit('12345')
        expect(await screen.findByTestId('core-totp-error')).toHaveTextContent('coreTotp.errors.sixDigits')
        expect(mocks.verify).not.toHaveBeenCalled()
    })
    it('discards the challenge on Back and uses a newly issued challenge next time', async () => {
        await begin()
        fireEvent.click(screen.getByTestId('core-totp-back'))
        mocks.login.mockResolvedValueOnce({ status: 'totp-required', challenge: { mode: 'verify', sessionId: 'new-challenge' } })
        fireEvent.change(screen.getByTestId('login-password'), { target: { value: 'new-password' } })
        fireEvent.click(screen.getByTestId('login-submit'))
        await screen.findByTestId('core-totp-code')
        submit()
        await screen.findByTestId('destination')
        expect(mocks.verify).toHaveBeenCalledWith(expect.objectContaining({ sessionId: 'new-challenge' }))
    })
    it('blocks more submits when the code was accepted but the account could not be loaded', async () => {
        mocks.verify.mockRejectedValueOnce(new SessionHydrationError(new Error('me failed')))
        await begin()
        submit()
        expect(await screen.findByTestId('core-totp-error')).toHaveTextContent('coreTotp.errors.sessionLoadFailed')
        expect(screen.getByTestId('core-totp-submit')).toBeDisabled()
        fireEvent.submit(screen.getByTestId('core-totp-form'))
        expect(mocks.verify).toHaveBeenCalledTimes(1)
        expect(screen.queryByTestId('destination')).not.toBeInTheDocument()
        fireEvent.click(screen.getByTestId('core-totp-back'))
        expect(screen.getByTestId('login-password')).toBeInTheDocument()
    })
    it.each([
        ['a network failure', new TypeError('Failed to fetch')],
        ['an unknown problem code', new ApiFetchError('Server error', { status: 500, code: 'internal' })],
    ])('shows the generic error after %s and allows a retry', async (_label, error) => {
        mocks.verify.mockRejectedValueOnce(error)
        await begin()
        submit()
        expect(await screen.findByTestId('core-totp-error')).toHaveTextContent('coreTotp.errors.failed')
        expect(screen.getByTestId('core-totp-submit')).not.toBeDisabled()
        submit('654321')
        await screen.findByTestId('destination')
        expect(mocks.verify).toHaveBeenCalledTimes(2)
    })
    it('does not submit a single-use code twice while verification is pending', async () => {
        let finish!: () => void
        mocks.verify.mockImplementationOnce(() => new Promise<void>(resolve => { finish = resolve }))
        await begin()
        submit()
        fireEvent.submit(screen.getByTestId('core-totp-form'))
        expect(mocks.verify).toHaveBeenCalledTimes(1)
        expect(screen.getByTestId('core-totp-back')).toBeDisabled()
        finish()
        await waitFor(() => expect(screen.getByTestId('destination')).toBeInTheDocument())
    })
})

it('does not restore a discarded challenge after the login screen unmounts', async () => {
    await begin()
    cleanup()
    render(<App />)
    expect(screen.getByTestId('login-password')).toBeInTheDocument()
    expect(screen.queryByTestId('core-totp-code')).not.toBeInTheDocument()
    expect(mocks.verify).not.toHaveBeenCalled()
    expect(Object.values(localStorage)).toEqual([])
    expect(Object.values(sessionStorage)).toEqual([])
})
