import { useCallback, useEffect, useState } from 'react'
import { Alert, Button, Card, Checkbox, Form, Input, InputNumber, Space, Spin, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { coreRequest } from '@features/auth/core/session'
import { useAuth } from '@features/auth/useAuth'
import { ApiFetchError } from '@shared/api/apiFetch'
import { notifyError } from '@shared/ui/feedback/notifyError'

import { LdapDirectoriesSection } from './LdapDirectoriesSection'
import { exampleText, groupSettings, newOidcProvider, normalizeSettings, prepareLdap } from './ldapSettings'
import type { LdapDirectory, OidcProvider as Provider, SettingValues, SettingsResponse, SettingsTemplates } from './ldapSettings'

type Settings = SettingValues
const brokerKeys = ['broker.host', 'broker.port', 'broker.virtual-host', 'broker.username', 'broker.password']
export default function CoreSettingsPage() {
    const { normalizedUser } = useAuth()
    const { t } = useTranslation('auth')
    const [settings, setSettings] = useState<Settings>()
    const [grouped, setGrouped] = useState(false)
    const [templates, setTemplates] = useState<SettingsTemplates>({})
    const [templatesFailed, setTemplatesFailed] = useState(false)
    const [directories, setDirectories] = useState<LdapDirectory[]>([])
    const [changes, setChanges] = useState<Record<string, unknown>>({})
    const [providers, setProviders] = useState<Provider[]>([])
    const [errors, setErrors] = useState<Record<string, string>>({})
    const [busy, setBusy] = useState(false)
    const [denied, setDenied] = useState(false)
    const [loadFailed, setLoadFailed] = useState(false)
    const admin = normalizedUser?.roles.includes('ADMIN')
    const report = useCallback((error: unknown) => {
        if (error instanceof ApiFetchError && error.status === 403) { setDenied(true); return }
        if (error instanceof ApiFetchError && error.code === 'invalid-settings') {
            const body = error.body as { errors: { key: string; problem: string }[] }
            setErrors(Object.fromEntries(body.errors.map(item => [item.key,
                item.problem === 'ldap-bind-refused' ? t('settings.ldap.bindRefused')
                    : item.problem === 'no-ldap-server' ? t('settings.ldap.noServer')
                    : item.key === 'broker.port' && item.problem === 'invalid-value'
                    ? t('settings.invalidPort')
                    : t(item.problem === 'no-discovery-document' ? 'settings.discoveryFailed'
                        : item.problem === 'unknown-key' ? 'settings.unknownKey' : 'settings.invalidValue'),
            ])))
        } else notifyError(t('settings.failed'))
    }, [t])
    const apply = useCallback((response: SettingsResponse, templateData: SettingsTemplates, templateLoadFailed: boolean) => {
        const data = normalizeSettings(response)
        setGrouped(!Object.keys(response).some(key => key.includes('.')))
        setSettings(data)
        setTemplates(templateData)
        setTemplatesFailed(templateLoadFailed)
        setProviders((data['oidc.providers']?.value as Provider[] ?? []).map(provider => ({ ...provider, 'client-secret': undefined })))
        setDirectories((data['ldap.directories']?.value as LdapDirectory[] ?? []).map(directory => ({ ...directory, 'bind-password': undefined })))
        setChanges({}); setErrors({}); setLoadFailed(false)
    }, [])
    const fetchSettings = useCallback(async () => {
        const response = await coreRequest<SettingsResponse>('/settings')
        const hasLdap = Object.hasOwn(response, 'ldap') || Object.hasOwn(response, 'ldap.directories')
        if (hasLdap || Object.hasOwn(response, 'oidc') || Object.hasOwn(response, 'oidc.providers')) {
            try {
                const templateData = await coreRequest<SettingsTemplates>('/settings/templates')
                return { response, templateData, templateLoadFailed: false }
            } catch (error) {
                if (error instanceof ApiFetchError && error.status === 401) throw error
                // OIDC providers stay editable without templates (only their placeholders and defaults are missing), so only LDAP reports the failure.
                return { response, templateData: {}, templateLoadFailed: hasLdap }
            }
        }
        return { response, templateData: {}, templateLoadFailed: false }
    }, [])
    const load = useCallback(async () => {
        const { response, templateData, templateLoadFailed } = await fetchSettings()
        apply(response, templateData, templateLoadFailed)
    }, [apply, fetchSettings])
    useEffect(() => {
        if (!admin) return
        let active = true
        void fetchSettings().then(({ response, templateData, templateLoadFailed }) => {
            if (active) apply(response, templateData, templateLoadFailed)
        }).catch(error => {
            if (!active) return
            setLoadFailed(true)
            report(error)
        })
        return () => { active = false }
    }, [admin, apply, fetchSettings, report])
    const changeProvider = (index: number, key: keyof Provider, value: string | boolean) => {
        const next = providers.map((provider, i) => i === index ? { ...provider, [key]: value } : provider)
        setProviders(next); setChanges(previous => ({ ...previous, 'oidc.providers': next }))
    }
    const save = async () => {
        const fieldErrors: Record<string, string> = {}
        const patch = { ...changes }
        if (patch['broker.port'] === '') fieldErrors['broker.port'] = t('settings.invalidPort')
        if (patch['broker.password'] === '****') fieldErrors['broker.password'] = t('settings.masked')
        if (patch['oidc.providers'] !== undefined && patch['oidc.providers'] !== null) {
            const original = settings?.['oidc.providers']?.value as Provider[] ?? []
            patch['oidc.providers'] = providers.map((provider, i) => {
                if (!/^[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])?$/.test(provider.id)) fieldErrors[`oidc.providers[${i}].id`] = t('settings.invalidId')
                try { if (new URL(provider['issuer-url']).protocol !== 'https:') throw new Error() }
                catch { fieldErrors[`oidc.providers[${i}].issuer-url`] = t('settings.https') }
                const old = original.find(item => item.id === provider.id)
                if ((!old || old['issuer-url'] !== provider['issuer-url']) && !provider['client-secret']) fieldErrors[`oidc.providers[${i}].client-secret`] = t('settings.secretRequired')
                const cleaned = { ...provider }
                if (!cleaned['client-secret']) delete cleaned['client-secret']
                if (cleaned['client-secret'] === '****') fieldErrors[`oidc.providers[${i}].client-secret`] = t('settings.masked')
                return cleaned
            })
        }
        if (patch['ldap.directories'] !== undefined && patch['ldap.directories'] !== null) {
            const prepared = prepareLdap(directories, settings?.['ldap.directories']?.value as LdapDirectory[] ?? [], templates.ldap?.directories?.['max-items'] ?? null, (key, options) => t(key, options))
            patch['ldap.directories'] = prepared.value
            Object.assign(fieldErrors, prepared.errors)
        }
        setErrors(fieldErrors)
        if (Object.keys(fieldErrors).length) return
        setBusy(true)
        try { await coreRequest('/settings', 'PATCH', grouped ? groupSettings(patch) : patch); await load() } catch (error) { report(error) } finally { setBusy(false) }
    }
    if (!admin || denied) return <Alert data-testid="settings-access-denied" type="error" title={t('settings.accessDenied')} />
    if (loadFailed && !settings) return <Alert data-testid="settings-load-error" type="error" title={t('settings.failed')} />
    if (!settings) return <Spin data-testid="settings-loading" />
    return <Card title={t('settings.title')} data-testid="core-settings">
        <Form autoComplete="off" layout="vertical" onFinish={() => void save()}>
            {brokerKeys.map(key => {
                const changed = Object.hasOwn(changes, key)
                const value = changed ? changes[key] : key === 'broker.password' ? '' : settings[key]?.value
                return <Form.Item key={key} label={t(`settings.fields.${key.replace('broker.', '')}`)} validateStatus={errors[key] ? 'error' : undefined} help={errors[key]}>
                    <Space wrap>
                        {key === 'broker.port' ? <InputNumber data-testid={key} value={value === null || value === '' ? null : Number(value)} onChange={v => setChanges(previous => ({ ...previous, [key]: v ?? '' }))} /> :
                            key === 'broker.password' ? <Input.Password name="broker-secret" autoComplete="new-password" data-testid={key} placeholder={String(settings[key]?.value ?? '')} value={String(value ?? '')} onChange={e => setChanges(previous => { const next = { ...previous }; if (e.target.value) next[key] = e.target.value; else delete next[key]; return next })} /> :
                            <Input name={key} autoComplete="off" data-testid={key} value={String(value ?? '')} onChange={e => setChanges(previous => ({ ...previous, [key]: e.target.value }))} />}
                        {settings[key]?.default !== undefined && <Typography.Text type="secondary">{t(settings[key]?.default ? 'settings.default' : 'settings.custom')}</Typography.Text>}
                        <Button data-testid={`${key}-reset`} onClick={() => setChanges(previous => ({ ...previous, [key]: null }))}>{t('settings.reset')}</Button>
                    </Space>
                </Form.Item>
            })}
            <Typography.Title level={4}>{t('settings.providers')}</Typography.Title>
            {errors['oidc.providers'] && <Alert type="error" title={errors['oidc.providers']} />}
            {providers.map((provider, index) => <Card key={index} style={{ marginBottom: 16 }}>
                {(['id', 'display-name', 'issuer-url', 'client-id', 'client-secret'] as const).map(key => {
                    const path = `oidc.providers[${index}].${key}`
                    const error = errors[path] ?? errors[`oidc.providers.${index}.${key}`]
                    const placeholder = exampleText(templates.oidc?.providers?.fields[key])
                    return <Form.Item key={key} label={t(`settings.fields.${key}`)} help={error} validateStatus={error ? 'error' : undefined}>
                        {key === 'client-secret' ? <Input.Password name={`oidc-secret-${index}`} autoComplete="new-password" data-testid={path} placeholder={placeholder} value={provider[key] ?? ''} onChange={e => changeProvider(index, key, e.target.value)} /> :
                            <Input data-testid={path} placeholder={placeholder} value={provider[key]} onChange={e => changeProvider(index, key, e.target.value)} />}
                    </Form.Item>
                })}
                <Checkbox data-testid={`provider-${index}-email-link`} checked={provider['email-link']} onChange={e => changeProvider(index, 'email-link', e.target.checked)}>{t('settings.fields.email-link')}</Checkbox>
                <Button data-testid={`provider-${index}-remove`} onClick={() => { const next = providers.filter((_, i) => i !== index); setProviders(next); setChanges(previous => ({ ...previous, 'oidc.providers': next })) }}>{t('settings.remove')}</Button>
            </Card>)}
            <Space wrap>
                <Button data-testid="provider-add" onClick={() => { const next = [...providers, newOidcProvider(templates.oidc?.providers)]; setProviders(next); setChanges(previous => ({ ...previous, 'oidc.providers': next })) }}>{t('settings.add')}</Button>
                <Button data-testid="providers-reset" onClick={() => { setProviders([]); setChanges(previous => ({ ...previous, 'oidc.providers': null })) }}>{t('settings.reset')}</Button>
            </Space>
            {templatesFailed && <Alert data-testid="ldap-templates-error" type="warning" title={t('settings.ldap.templatesFailed')} />}
            {settings['ldap.directories'] && templates.ldap?.directories && <LdapDirectoriesSection directories={directories} originals={settings['ldap.directories'].value as LdapDirectory[]} template={templates.ldap.directories} errors={errors} disabled={busy} onChange={next => {
                setDirectories(next ?? [])
                setChanges(previous => ({ ...previous, 'ldap.directories': next }))
            }} />}
            <Space wrap style={{ marginTop: 16 }}>
                <Button type="primary" htmlType="submit" data-testid="settings-save" loading={busy} disabled={!Object.keys(changes).length}>{t('settings.save')}</Button>
            </Space>
        </Form>
    </Card>
}
