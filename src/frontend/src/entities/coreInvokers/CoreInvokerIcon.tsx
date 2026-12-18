import { useEffect, useState } from 'react'
import { Avatar, Tooltip } from 'antd'
import { useTranslation } from 'react-i18next'
import { useAuth } from '@features/auth/useAuth'
import { loadInvokerIcon } from './iconCache'
import { problem } from './helpers'

export function CoreInvokerIcon({ invokerKey, fingerprint }: { invokerKey: string; fingerprint: string | null }) {
    const { user } = useAuth()
    const { t } = useTranslation('auth')
    const scope = `${user?.tenantId ?? ''}:${user?.coreId ?? ''}`
    const identity = JSON.stringify([scope, invokerKey, fingerprint])
    const [image, setImage] = useState<{ identity: string; url?: string; code?: string }>()
    useEffect(() => {
        if (!fingerprint) return
        let active = true
        let url: string | undefined
        void loadInvokerIcon(scope, invokerKey, fingerprint).then(blob => {
            if (active) { url = URL.createObjectURL(blob); setImage({ identity, url }) }
        }).catch(error => { if (active) setImage({ identity, code: problem(error).code }) })
        return () => { active = false; if (url) URL.revokeObjectURL(url) }
    }, [scope, invokerKey, fingerprint, identity])
    const current = image?.identity === identity ? image : undefined
    return <Tooltip title={current?.code ? t(`invokers.errors.${current.code}`, { defaultValue: t('invokers.errors.request-failed') }) : undefined}>
        <Avatar shape="square" src={fingerprint ? current?.url : undefined} alt={t('invokers.icon')}>I</Avatar>
    </Tooltip>
}
