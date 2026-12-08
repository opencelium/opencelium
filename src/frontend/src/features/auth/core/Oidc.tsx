import { useEffect, useState } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { Button, Alert, Space } from 'antd'
import { useTranslation } from 'react-i18next'
import { coreRaw, saveCoreTokens, clearCoreSession, requireCoreBrowserSupport } from './session'
import type { CoreTokens } from './session'
import { loadCoreSession } from '../strategies/CoreSessionStrategy'
import { useAppDispatch } from '@shared/lib/storeHooks'
import { authActions } from '@entities/auth/model/authSlice'
import { notifyError } from '@shared/ui/feedback/notifyError'
import { PublicPageLayout } from '../ui/PublicPageLayout'
import { ApiFetchError } from '@shared/api/apiFetch'

const VERIFIER = 'oc_oidc_verifier'
const REMEMBER = 'oc_oidc_remember'
const RETURN = 'oc_oidc_return'
const base64url = (bytes: Uint8Array) => btoa(String.fromCharCode(...bytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
export function OidcProviders({ remember }: { remember: boolean }) {
    const [providers, setProviders] = useState<{ id: string; displayName: string }[]>([])
    const { t } = useTranslation('auth')
    useEffect(() => { let active = true; void coreRaw<typeof providers>('/auth/oidc/providers').then(list => { if (active) setProviders(list) }).catch(() => undefined); return () => { active = false } }, [])
    const start = async (id: string) => {
        try {
            requireCoreBrowserSupport()
            const verifier = base64url(crypto.getRandomValues(new Uint8Array(32)))
            sessionStorage.setItem(VERIFIER, verifier)
            sessionStorage.setItem(REMEMBER, String(remember))
            sessionStorage.setItem(RETURN, JSON.stringify(history.state?.usr?.from ?? null))
            const hash = base64url(new Uint8Array(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier))))
            window.location.assign(`/api/auth/oidc/${encodeURIComponent(id)}/login?login-verifier-hash=${hash}`)
        } catch (cause) {
            notifyError(t(cause instanceof ApiFetchError && cause.code === 'secure-context-required' ? 'error:api.login.secure-context-required' : 'error:api.login.failed'))
        }
    }
    return <Space orientation="vertical">{providers.map(provider => <Button key={provider.id} data-testid={`oidc-provider-${provider.id}`} onClick={() => void start(provider.id)}>{t('core.provider', { name: provider.displayName })}</Button>)}</Space>
}
let exchange: { code: string; promise: Promise<CoreTokens> } | undefined
export default function OidcCallback() {
    const [params] = useState(() => new URLSearchParams(window.location.hash.slice(1)))
    const [error, setError] = useState('')
    const dispatch = useAppDispatch()
    const navigate = useNavigate()
    const { t } = useTranslation(['auth', 'error'])
    useEffect(() => {
        let active = true
        const run = async () => {
            const code = params.get('code')
            try {
                const failure = params.get('error')
                if (failure) throw new ApiFetchError('OIDC login failed', { status: 400, code: failure })
                const verifier = sessionStorage.getItem(VERIFIER)
                if (!code || !verifier) throw new ApiFetchError('Invalid callback', { status: 400, code: 'login-expired' })
                if (exchange?.code !== code) exchange = { code, promise: coreRaw<CoreTokens>('/auth/login-code', code, 'POST', { loginVerifier: verifier }) }
                const tokens = await exchange.promise
                if (!active) return
                saveCoreTokens(tokens, sessionStorage.getItem(REMEMBER) !== 'false')
                sessionStorage.removeItem(VERIFIER)
                const session = await loadCoreSession()
                if (!active) return
                dispatch(authActions.setSession(session))
                const from = JSON.parse(sessionStorage.getItem(RETURN) ?? 'null') as { pathname?: string; search?: string; hash?: string } | null
                const path = from?.pathname?.startsWith('/') && !from.pathname.startsWith('//') ? `${from.pathname}${from.search ?? ''}${from.hash ?? ''}` : '/'
                navigate(path, { replace: true })
            } catch (cause) {
                if (!active) return
                if (cause instanceof ApiFetchError && cause.status === 401) {
                    clearCoreSession(); dispatch(authActions.clearSession())
                    const from = JSON.parse(sessionStorage.getItem(RETURN) ?? 'null') as unknown
                    navigate('/login', { replace: true, state: { from } })
                }
                const key = cause instanceof ApiFetchError ? cause.code : undefined
                const message = t(`error:api.oidc.${key ?? 'idp-error'}`, { defaultValue: t('error:api.login.failed') })
                setError(message); notifyError(message)
            } finally {
                if (active) {
                    sessionStorage.removeItem(VERIFIER); sessionStorage.removeItem(REMEMBER); sessionStorage.removeItem(RETURN)
                    history.replaceState(history.state, '', location.pathname + location.search)
                }
            }
        }
        void run()
        return () => { active = false }
    }, [dispatch, navigate, params, t])
    return <PublicPageLayout><Space orientation="vertical">{error && <Alert type="error" title={error} />}<Link data-testid="oidc-back" to="/login">{t('auth:core.back')}</Link></Space></PublicPageLayout>
}
