import { useEffect, useRef, useState } from 'react'
import { Alert, Button, Card, Space, Spin, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { coreRequest } from '../session'
import type { CoreUser } from '../../strategies/CoreSessionStrategy'
import { CoreTotpDialog } from './CoreTotpDialog'
export default function CoreProfilePage() {
    const { t } = useTranslation('auth')
    const [user, setUser] = useState<CoreUser>()
    const [failed, setFailed] = useState(false)
    const [attempt, setAttempt] = useState(0)
    const [unavailable, setUnavailable] = useState(false)
    const [mode, setMode] = useState<'setup' | 'disable'>()
    const toggleRef = useRef<HTMLButtonElement>(null)
    const closeDialog = () => {
        setMode(undefined)
        queueMicrotask(() => toggleRef.current?.focus())
    }
    useEffect(() => {
        let active = true
        void coreRequest<CoreUser>('/auth/me').then(value => { if (active) setUser(value) }).catch(() => { if (active) setFailed(true) })
        return () => { active = false }
    }, [attempt])
    if (failed) return <Alert data-testid="core-profile-error" type="error" title={t('profileTotp.errors.loadFailed')}
        action={<Button onClick={() => { setFailed(false); setAttempt(value => value + 1) }}>{t('profileTotp.retry')}</Button>} />
    if (!user) return <Spin data-testid="core-profile-loading" />
    return <Card title={t('profileTotp.profile')} data-testid="core-profile">
        <Space orientation="vertical" style={{ width: '100%' }}>
            <Typography.Text>{user.username}</Typography.Text>
            {user.email && <Typography.Text>{user.email}</Typography.Text>}
            <Typography.Title level={4}>{t('profileTotp.title')}</Typography.Title>
            <Typography.Text data-testid="profile-totp-status">{t(user.totpOn ? 'profileTotp.on' : 'profileTotp.off')}</Typography.Text>
            {unavailable && <Alert data-testid="profile-totp-unavailable" type="info" title={t('profileTotp.errors.totp-not-available')} />}
            <Button ref={toggleRef} data-testid="profile-totp-toggle" disabled={unavailable} onClick={() => setMode(user.totpOn ? 'disable' : 'setup')}>{t(user.totpOn ? 'profileTotp.disable' : 'profileTotp.enable')}</Button>
        </Space>
        {mode && <CoreTotpDialog mode={mode} username={user.username} onClose={closeDialog} onStatus={enabled => setUser(previous => previous && { ...previous, totpOn: enabled })} onUnavailable={() => setUnavailable(true)} />}
    </Card>
}
