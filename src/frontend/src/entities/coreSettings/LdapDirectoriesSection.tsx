import { Alert, Button, Card, Checkbox, Form, Input, InputNumber, Space, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { ldapLimitReached, ldapTextFields, newLdapDirectory } from './ldapSettings'
import type { LdapDirectory, LdapField, LdapTemplate } from './ldapSettings'

type Props = {
    directories: LdapDirectory[]
    originals: LdapDirectory[]
    template: LdapTemplate
    errors: Record<string, string>
    disabled: boolean
    onChange: (directories: LdapDirectory[] | null) => void
}
export function LdapDirectoriesSection({ directories, originals, template, errors, disabled, onChange }: Props) {
    const { t } = useTranslation('auth')
    const update = (index: number, key: LdapField, value: unknown) => onChange(directories.map((item, i) => i === index ? { ...item, [key]: value } : item))
    const placeholder = (key: LdapField) => {
        const example = template.fields[key]?.example
        return example == null ? undefined : Array.isArray(example) ? example.join('\n') : String(example)
    }
    const maxItems = template['max-items']
    const limitReached = ldapLimitReached(directories.length, maxItems)
    const fieldError = (path: string) => errors[path] ?? errors[path.replace(/\[(\d+)\]/g, '.$1')]
    return <section data-testid="ldap-directories">
        <Typography.Title level={4}>{t('settings.ldap.title')}</Typography.Title>
        {directories.length !== 1 && errors['ldap.directories'] && <Alert data-testid="ldap-error" type="error" title={errors['ldap.directories']} />}
        {directories.map((directory, index) => {
            const path = `ldap.directories[${index}]`
            const directoryError = fieldError(path) ?? (directories.length === 1 ? errors['ldap.directories'] : undefined)
            const insecure = directory['plain-ldap'] || directory['server-urls'].some(url => /^ldap:\/\//i.test(url))
            return <Card key={index} data-testid={`ldap-directory-${index}`} style={{ marginBottom: 16 }}>
                {directoryError && <Alert data-testid={`ldap-directory-${index}-error`} type="error" title={directoryError} />}
                {insecure && <Alert data-testid={`ldap-directory-${index}-warning`} type="warning" showIcon title={t('settings.ldap.unencrypted')} />}
                {ldapTextFields.map(key => <Form.Item key={key} label={t(`settings.ldap.fields.${key}`)} help={fieldError(`${path}.${key}`)} validateStatus={fieldError(`${path}.${key}`) ? 'error' : undefined}>
                    <Input data-testid={`${path}.${key}`} disabled={disabled} value={directory[key]} placeholder={placeholder(key)} onChange={event => update(index, key, event.target.value)} />
                </Form.Item>)}
                <Form.Item label={t('settings.ldap.fields.server-urls')} help={fieldError(`${path}.server-urls`)} validateStatus={fieldError(`${path}.server-urls`) ? 'error' : undefined}>
                    <Input.TextArea data-testid={`${path}.server-urls`} disabled={disabled} value={directory['server-urls'].join('\n')} placeholder={placeholder('server-urls')} onChange={event => update(index, 'server-urls', event.target.value.split(/\r?\n/))} />
                </Form.Item>
                <Form.Item label={t('settings.ldap.fields.bind-password')} help={fieldError(`${path}.bind-password`) ?? t(originals.some(item => item.id === directory.id) ? 'settings.ldap.keepPassword' : 'settings.ldap.newPassword')} validateStatus={fieldError(`${path}.bind-password`) ? 'error' : undefined}>
                    <Input type="password" autoComplete="new-password" data-testid={`${path}.bind-password`} disabled={disabled} value={directory['bind-password'] ?? ''} onChange={event => update(index, 'bind-password', event.target.value)} />
                </Form.Item>
                <Form.Item label={t('settings.ldap.fields.timeout-seconds')} help={fieldError(`${path}.timeout-seconds`)} validateStatus={fieldError(`${path}.timeout-seconds`) ? 'error' : undefined}>
                    <InputNumber data-testid={`${path}.timeout-seconds`} disabled={disabled} value={directory['timeout-seconds']} placeholder={placeholder('timeout-seconds')} onChange={value => update(index, 'timeout-seconds', value)} />
                </Form.Item>
                <Space wrap>
                    <Checkbox data-testid={`${path}.plain-ldap`} disabled={disabled} checked={directory['plain-ldap']} onChange={event => update(index, 'plain-ldap', event.target.checked)}>{t('settings.ldap.fields.plain-ldap')}</Checkbox>
                    <Button data-testid={`ldap-directory-${index}-remove`} disabled={disabled} onClick={() => onChange(directories.filter((_, i) => i !== index))}>{t('settings.ldap.remove')}</Button>
                </Space>
            </Card>
        })}
        <Space wrap>
            <Button data-testid="ldap-add" disabled={disabled || limitReached} onClick={() => onChange([...directories, newLdapDirectory(template)])}>{t('settings.ldap.add')}</Button>
            <Button data-testid="ldap-reset" disabled={disabled} onClick={() => onChange(null)}>{t('settings.reset')}</Button>
            {limitReached && <Typography.Text data-testid="ldap-limit" type="secondary">{t('settings.ldap.limitReached', { max: maxItems })}</Typography.Text>}
        </Space>
    </section>
}
