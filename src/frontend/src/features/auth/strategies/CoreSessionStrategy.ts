import type { AuthSession, AuthUser, LoginResult, TotpValidateInput } from '@entities/auth/model/types'
import { SessionHydrationError } from './PasswordStrategy'
import type { AuthStrategy } from './AuthStrategy'
import { coreRaw, coreRequest, readCoreTokens, saveCoreTokens, clearCoreSession, refreshCore, requireCoreBrowserSupport } from '../core/session'
import type { CoreTokens } from '../core/session'
import { ApiFetchError } from '@shared/api/apiFetch'
import { errorBus } from '@shared/errors/api/errorBus'

export type CoreUser = { id: string; username: string; email: string | null; tenantId: string; roles: string[]; totpOn: boolean }
export async function loadCoreSession(): Promise<AuthSession> {
    const user = await coreRequest<CoreUser>('/auth/me')
    const mapped: AuthUser = {
        coreId: user.id, tenantId: user.tenantId, roles: user.roles,
        userId: 0, username: user.username, email: user.email, totpEnabled: user.totpOn === true,
        userGroup: { groupId: 0, name: user.roles[0] ?? '', description: null, icon: null, components: [] },
        userDetail: { name: user.username, surname: '', userTitle: null, phoneNumber: null, department: null,
            organization: null, profilePicture: null, appTour: false, theme: null, themeSync: false,
            lang: 'eng', bitbucketUser: null, bitbucketPassword: null, requestTime: 0 }, widgetSettings: [],
    }
    return { accessToken: readCoreTokens()!.sessionJwt, user: mapped, normalizedUser: { roles: user.roles, permissions: [] } }
}
export class CoreSessionStrategy implements AuthStrategy<{ email: string; password: string; remember?: boolean }> {
    private restoringToken?: string
    async login({ email, password, remember = true }: { email: string; password: string; remember?: boolean }): Promise<LoginResult> {
        requireCoreBrowserSupport()
        const response = await coreRaw<CoreTokens | { totpChallenge: string }>('/auth', undefined, 'POST', { username: email, password })
        if ('totpChallenge' in response) return { status: 'totp-required', challenge: { mode: 'verify', sessionId: response.totpChallenge } }
        return { status: 'authenticated', session: await this.completeLogin(response, remember) }
    }
    async validateTotp({ code, sessionId, remember = true }: TotpValidateInput): Promise<AuthSession> {
        requireCoreBrowserSupport()
        const tokens = await coreRaw<CoreTokens>('/auth/totp/login', undefined, 'POST', { totpChallenge: sessionId, code })
        return this.completeLogin(tokens, remember)
    }
    private async completeLogin(tokens: CoreTokens, remember: boolean): Promise<AuthSession> {
        saveCoreTokens(tokens, remember)
        try { return await loadCoreSession() }
        catch (error) { clearCoreSession(); throw new SessionHydrationError(error) }
    }
    async refresh() {
        const tokens = readCoreTokens()
        if (!tokens) { this.restoringToken = undefined; return null }
        this.restoringToken ??= tokens.refreshToken
        await refreshCore(true, this.restoringToken)
        const session = await loadCoreSession()
        this.restoringToken = undefined
        return session
    }
    async logout() {
        try {
            await navigator.locks.request('oc-core-refresh', async () => {
                const tokens = readCoreTokens()
                if (tokens) await coreRaw('/auth/logout', tokens.refreshToken, 'POST')
            })
        } catch (error) {
            if (!(error instanceof ApiFetchError && error.status === 401)) {
                errorBus.emit({ type: 'UNKNOWN', messageKey: 'logout.failed' })
            }
        } finally { clearCoreSession(true) }
    }
}
