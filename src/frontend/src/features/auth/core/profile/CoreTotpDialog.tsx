import { useCallback, useEffect, useRef, useState } from 'react'
import { Alert, Button, Checkbox, Input, Modal, QRCode, Space, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { ApiFetchError } from '@shared/api/apiFetch'
import { coreRequest } from '../session'

type Setup = { totpSecret: string; otpauthUri: string }
type Props = { mode: 'setup' | 'disable'; username: string; onClose: () => void; onStatus: (enabled: boolean) => void; onUnavailable: () => void }
const problems = new Set(['totp-not-available', 'totp-on', 'totp-off', 'no-totp-setup', 'invalid-totp-code', 'invalid-credentials', 'totp-blocked', 'session-ended'])
export function CoreTotpDialog({ mode, username, onClose, onStatus, onUnavailable }: Props) {
    const { t } = useTranslation('auth')
    const [setup, setSetup] = useState<Setup>()
    const [recoveryCodes, setRecoveryCodes] = useState<string[]>()
    const [saved, setSaved] = useState(false)
    const [code, setCode] = useState('')
    const [password, setPassword] = useState('')
    const [error, setError] = useState('')
    const [actionError, setActionError] = useState('')
    const [blocked, setBlocked] = useState(false)
    const [busy, setBusy] = useState(mode === 'setup')
    const active = useRef(false)
    const submitting = useRef(false)
    const setupRequest = useRef<Promise<Setup> | undefined>(undefined)
    const onStatusRef = useRef(onStatus)
    const onUnavailableRef = useRef(onUnavailable)
    useEffect(() => { onStatusRef.current = onStatus; onUnavailableRef.current = onUnavailable }, [onStatus, onUnavailable])
    const report = useCallback((cause: unknown) => {
        const problem = cause instanceof ApiFetchError && problems.has(cause.code ?? '') ? cause.code! : 'failed'
        setError(problem)
        if (['totp-blocked', 'totp-not-available', 'totp-on', 'totp-off', 'no-totp-setup', 'session-ended'].includes(problem)) setBlocked(true)
        if (problem === 'totp-not-available') onUnavailableRef.current()
        if (problem === 'totp-on') onStatusRef.current(true)
        if (problem === 'totp-off') onStatusRef.current(false)
    }, [])
    useEffect(() => {
        active.current = true
        if (mode === 'setup') {
            setupRequest.current ??= coreRequest<Setup>('/auth/totp/setup', 'POST')
            void setupRequest.current.then(value => {
                if (active.current) setSetup(value)
            }).catch(cause => { if (active.current) report(cause) }).finally(() => { if (active.current) setBusy(false) })
        }
        return () => { active.current = false }
    }, [mode, report])
    const close = () => {
        if (busy || (recoveryCodes && !saved)) return
        active.current = false
        setupRequest.current = undefined
        setSetup(undefined); setRecoveryCodes(undefined); setCode(''); setPassword('')
        onClose()
    }
    const submit = async () => {
        if (submitting.current || blocked) return
        const value = code.replace(mode === 'disable' ? /[\s-]/g : /\s/g, '')
        if (mode === 'setup' ? !/^\d{6}$/.test(value) : !value || !password) {
            setError(mode === 'setup' ? 'sixDigits' : 'required')
            return
        }
        if (mode === 'disable' && !/^(?:\d{6}|\d{10})$/.test(value)) {
            setError('invalidCodeFormat')
            return
        }
        submitting.current = true; setBusy(true); setError('')
        try {
            if (mode === 'setup') {
                const response = await coreRequest<{ recoveryCodes: string[] }>('/auth/totp/confirm', 'POST', { code: value })
                if (!active.current) return
                setupRequest.current = undefined
                setRecoveryCodes(response.recoveryCodes); setSetup(undefined); setCode('')
                onStatusRef.current(true)
            } else {
                await coreRequest('/auth/totp/disable', 'POST', { password, code: value })
                if (!active.current) return
                setPassword(''); setCode(''); onStatusRef.current(false); onClose()
            }
        } catch (cause) { if (active.current) report(cause) }
        finally { submitting.current = false; if (active.current) setBusy(false) }
    }
    const copy = async () => {
        setActionError('')
        try { await navigator.clipboard.writeText(recoveryCodes!.join('\n')) }
        catch { if (active.current) setActionError('copyFailed') }
    }
    const download = () => {
        setActionError('')
        let url: string | undefined
        const link = document.createElement('a')
        try {
            url = URL.createObjectURL(new Blob([recoveryCodes!.join('\n') + '\n'], { type: 'text/plain;charset=utf-8' }))
            link.href = url; link.download = 'opencelium-recovery-codes.txt'
            document.body.appendChild(link); link.click()
        } catch { setActionError('downloadFailed') }
        finally { link.remove(); if (url) URL.revokeObjectURL(url) }
    }
    return <Modal open title={t(recoveryCodes ? 'profileTotp.recoveryTitle' : mode === 'setup' ? 'profileTotp.enable' : 'profileTotp.disable')}
        data-testid="profile-totp-dialog" onCancel={close} focusTriggerAfterClose={false} closable={!busy && !recoveryCodes} maskClosable={false} keyboard={!busy && !recoveryCodes}
        footer={recoveryCodes ? <Button data-testid="profile-totp-done" type="primary" disabled={!saved} onClick={close}>{t('profileTotp.done')}</Button> :
            <Space><Button data-testid="profile-totp-cancel" disabled={busy} onClick={close}>{t('profileTotp.cancel')}</Button>
                <Button data-testid="profile-totp-submit" type="primary" htmlType="submit" form="profile-totp-form" loading={busy} disabled={busy || blocked || (mode === 'setup' && !setup)}>{t(mode === 'setup' ? 'profileTotp.confirm' : 'profileTotp.disable')}</Button></Space>}>
        {error && <Alert data-testid="profile-totp-error" role="alert" type="error" title={t(`profileTotp.errors.${error}`)} />}
        {recoveryCodes ? <Space orientation="vertical" style={{ width: '100%' }}>
            <Alert type="warning" title={t('profileTotp.recoveryWarning')} />
            <ul data-testid="profile-totp-recovery-codes">{recoveryCodes.map(item => <li key={item}><Typography.Text code>{item}</Typography.Text></li>)}</ul>
            <Space wrap><Button data-testid="profile-totp-copy" onClick={() => void copy()}>{t('profileTotp.copy')}</Button><Button data-testid="profile-totp-download" onClick={download}>{t('profileTotp.download')}</Button></Space>
            {actionError && <Alert role="alert" type="error" title={t(`profileTotp.errors.${actionError}`)} />}
            <Checkbox data-testid="profile-totp-saved" checked={saved} onChange={event => setSaved(event.target.checked)}>{t('profileTotp.saved')}</Checkbox>
        </Space> : <form id="profile-totp-form" onSubmit={event => { event.preventDefault(); if (!busy) void submit() }}
            onKeyDown={event => { if (event.key === 'Enter' && !event.nativeEvent.isComposing) { event.preventDefault(); if (!busy) void submit() } }}>
            {mode === 'disable' && <input type="text" name="username" autoComplete="username" value={username} readOnly hidden />}
            <Space orientation="vertical" style={{ width: '100%' }}>
            {mode === 'setup' && setup && <>
                <Typography.Paragraph>{t('profileTotp.scan')}</Typography.Paragraph>
                <QRCode type="svg" value={setup.otpauthUri} data-testid="profile-totp-qr" />
                <Typography.Text>{t('profileTotp.manualSecret')}</Typography.Text>
                <Typography.Text code data-testid="profile-totp-secret">{setup.totpSecret}</Typography.Text>
            </>}
            {mode === 'disable' && <><label htmlFor="profile-totp-password">{t('profileTotp.password')}</label><Input id="profile-totp-password" name="password" data-testid="profile-totp-password" type="password" autoComplete="current-password" value={password} disabled={busy || blocked} onChange={event => setPassword(event.target.value)} /></>}
            <label htmlFor="profile-totp-code">{t(mode === 'setup' ? 'profileTotp.code' : 'profileTotp.disableCode')}</label>
            <Input id="profile-totp-code" name="totp-code" data-testid="profile-totp-code" value={code} autoComplete="one-time-code" inputMode="numeric"
                disabled={busy || blocked || (mode === 'setup' && !setup)} onChange={event => setCode(event.target.value)} />
            </Space>
        </form>}
    </Modal>
}
