import { Alert, Checkbox, Form, Input, Select, Space, Switch, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import type { ConfigItem } from './types'
import type { ValuesDraft } from './helpers'
export function ValuesFields({ items, draft, onChange, disabled, editing, nonOwner, errors = {} }: { items: ConfigItem[]; draft: ValuesDraft; onChange: (value: ValuesDraft) => void; disabled?: boolean; editing?: boolean; nonOwner?: boolean; errors?: Record<string, string> }) {
    const { t } = useTranslation('auth')
    const field = (key: string) => ({ validateStatus: errors[key] ? 'error' as const : undefined, help: errors[key] })
    const update = (name: string, value: string) => onChange({ ...draft, values: { ...draft.values, [name]: value } })
    return <>
        {nonOwner && <Alert type="warning" showIcon title={t('connectors.nonOwnerCredentials')} style={{ marginBottom: 16 }} />}
        {items.filter(item => item.access !== 'private').map(item => <Form.Item key={item.name} label={item.name} required={item.required === true} {...field(`item:${item.name}`)}>
            <Space orientation="vertical" style={{ width: '100%' }}>
                {item.access === 'protected' ? <Input.Password aria-label={item.name} autoComplete="new-password" disabled={disabled || draft.removed.includes(item.name)} value={draft.values[item.name] ?? ''} placeholder={editing ? t('connectors.keepSecret') : undefined} onChange={event => update(item.name, event.target.value)} /> : <Input aria-label={item.name} disabled={disabled || draft.removed.includes(item.name)} value={draft.values[item.name] ?? ''} placeholder={item.value ?? undefined} onChange={event => update(item.name, event.target.value)} />}
                {editing && <Checkbox disabled={disabled} checked={draft.removed.includes(item.name)} onChange={event => onChange({ ...draft, removed: event.target.checked ? [...draft.removed, item.name] : draft.removed.filter(name => name !== item.name) })}>{t('connectors.removeValue')}</Checkbox>}
            </Space>
        </Form.Item>)}
        <Form.Item label={t('connectors.tls')} {...field('tlsCertificateCheck')}><Switch aria-label={t('connectors.tls')} checked={draft.tls} disabled={disabled} onChange={tls => onChange({ ...draft, tls })} /></Form.Item>
        {!draft.tls && <Alert type="warning" showIcon title={t('connectors.tlsWarning')} style={{ marginBottom: 16 }} />}
        {editing && <Form.Item><Checkbox disabled={disabled} checked={draft.acceptAddresses} onChange={event => onChange({ ...draft, acceptAddresses: event.target.checked })}>{t('connectors.acceptAddresses')}</Checkbox><Typography.Paragraph type="secondary">{t('connectors.addressHelp')}</Typography.Paragraph></Form.Item>}
        <Form.Item label={t('connectors.proxy.mode')} {...field('proxy.mode')}><Select aria-label={t('connectors.proxy.mode')} disabled={disabled} value={draft.proxy.mode} options={['inherit', 'own', 'none'].map(mode => ({ value: mode, label: t(`connectors.proxy.${mode}`) }))} onChange={mode => onChange({ ...draft, proxy: { mode } })} /></Form.Item>
        {draft.proxy.mode === 'own' && <>
            <Form.Item label={t('connectors.proxy.url')} required {...field('proxy.url')}><Input aria-label={t('connectors.proxy.url')} disabled={disabled} value={draft.proxy.url ?? ''} placeholder="http://proxy.example.com:3128" onChange={event => onChange({ ...draft, proxy: { ...draft.proxy, url: event.target.value } })} /></Form.Item>
            <Form.Item label={t('connectors.proxy.username')} {...field('proxy.username')}><Input aria-label={t('connectors.proxy.username')} autoComplete="off" disabled={disabled} value={draft.proxy.username ?? ''} onChange={event => onChange({ ...draft, proxy: { ...draft.proxy, username: event.target.value } })} /></Form.Item>
            <Form.Item label={t('connectors.proxy.password')} {...field('proxy.password')}><Input.Password aria-label={t('connectors.proxy.password')} autoComplete="new-password" disabled={disabled} value={draft.proxy.password ?? ''} placeholder={editing ? t('connectors.keepProxySecret') : undefined} onChange={event => onChange({ ...draft, proxy: { ...draft.proxy, password: event.target.value } })} /></Form.Item>
        </>}
    </>
}
