import { useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { Alert, Input } from 'antd'
import type { InputRef } from 'antd'
import { useTranslation } from 'react-i18next'
import type { TotpChallenge } from '@entities/auth/model/types'
import { useAuth } from '../useAuth'
import { SessionHydrationError } from '../strategies/PasswordStrategy'
import { ApiFetchError } from '@shared/api/apiFetch'
import { Button } from '@shared/ui/primitives/Button'
import { Card } from '@shared/ui/primitives/Card'
import { Typography } from '@shared/ui/primitives/Typography'

type Props = {
    challenge: TotpChallenge
    remember: boolean
    onBack: () => void
    onExpired: () => void
}

export function CoreTotpStep({ challenge, remember, onBack, onExpired }: Props) {
    const { validateTotp } = useAuth()
    const { t } = useTranslation('auth')
    const [code, setCode] = useState('')
    const [recovery, setRecovery] = useState(false)
    const [error, setError] = useState('')
    const [blocked, setBlocked] = useState(false)
    const [busy, setBusy] = useState(false)
    const submitting = useRef(false)
    const codeRef = useRef<InputRef>(null)
    useEffect(() => {
        if (!busy && error === 'invalid-totp-code') codeRef.current?.focus()
    }, [busy, error])
    const submit = async (event: FormEvent) => {
        event.preventDefault()
        if (blocked || submitting.current) return
        const value = code.replace(recovery ? /[\s-]/g : /\s/g, '')
        if (!(recovery ? /^\d{10}$/ : /^\d{6}$/).test(value)) {
            setError(recovery ? 'requiredRecovery' : 'sixDigits')
            return
        }
        submitting.current = true
        setBusy(true)
        setError('')
        try {
            await validateTotp({ sessionId: challenge.sessionId, code: value, remember })
        } catch (cause) {
            const problem = cause instanceof ApiFetchError ? cause.code : undefined
            if (problem === 'totp-challenge-ended') { onExpired(); return }
            if (problem === 'totp-blocked' || problem === 'user-locked' || problem === 'totp-not-available') {
                setBlocked(true)
                setError(problem)
            } else if (problem === 'invalid-totp-code') {
                setError('invalid-totp-code')
            } else if (cause instanceof SessionHydrationError) {
                setBlocked(true)
                setError('sessionLoadFailed')
            } else setError('failed')
        } finally {
            submitting.current = false
            setBusy(false)
        }
    }
    return <Card style={{ width: 400 }}>
        <form data-testid="core-totp-form" onSubmit={event => void submit(event)} style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
            <Typography variant="label" isBold>{t('coreTotp.title')}</Typography>
            <label htmlFor="core-totp-code">{t(recovery ? 'coreTotp.recoveryLabel' : 'coreTotp.codeLabel')}</label>
            <Input ref={codeRef} id="core-totp-code" data-testid="core-totp-code" value={code} onChange={event => setCode(event.target.value)}
                autoFocus autoComplete={recovery ? 'off' : 'one-time-code'} inputMode="numeric"
                disabled={busy || blocked} status={error ? 'error' : undefined}
                aria-invalid={!!error} aria-describedby={error ? 'core-totp-error' : undefined} />
            {error && <div id="core-totp-error"><Alert data-testid="core-totp-error" role="alert" type="error" title={t(`coreTotp.errors.${error}`)} /></div>}
            <Button type="link" testId="core-totp-recovery" disabled={busy || blocked} onClick={() => { setRecovery(!recovery); setCode(''); setError('') }}>
                {t(recovery ? 'coreTotp.useAuthenticator' : 'coreTotp.useRecovery')}
            </Button>
            <Button type="primary" htmlType="submit" testId="core-totp-submit" loading={busy} disabled={busy || blocked}>{t('totp.submit')}</Button>
            <Button type="link" testId="core-totp-back" disabled={busy} onClick={onBack}>{t('core.back')}</Button>
        </form>
    </Card>
}
