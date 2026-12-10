export type LdapDirectory = {
    id: string
    'server-urls': string[]
    'bind-dn': string
    'bind-password'?: string
    'user-search-base': string
    'user-search-filter': string
    'username-attribute': string
    'email-attribute': string
    'plain-ldap': boolean
    'timeout-seconds': number | null
}
export const ldapTextFields = ['id', 'bind-dn', 'user-search-base', 'user-search-filter', 'username-attribute', 'email-attribute'] as const
export type LdapField = keyof LdapDirectory
export type LdapTemplate = Partial<Record<LdapField, { default: unknown; example: unknown }>>
export type SettingsTemplates = { ldap?: { directories?: LdapTemplate } }
export type SettingValues = Record<string, { value: unknown; default?: boolean }>
export type SettingsResponse = Record<string, Record<string, unknown>>
export function normalizeSettings(data: SettingsResponse): SettingValues {
    const settings: SettingValues = {}
    for (const [group, values] of Object.entries(data)) {
        if (group.includes('.')) {
            settings[group] = { value: values.value, default: typeof values.default === 'boolean' ? values.default : undefined }
        } else {
            for (const [key, value] of Object.entries(values)) settings[`${group}.${key}`] = { value }
        }
    }
    return settings
}
export function groupSettings(patch: Record<string, unknown>) {
    const grouped: Record<string, Record<string, unknown>> = {}
    for (const [path, value] of Object.entries(patch)) {
        const dot = path.indexOf('.')
        const group = path.slice(0, dot)
        grouped[group] ??= {}
        grouped[group][path.slice(dot + 1)] = value
    }
    return grouped
}
export function newLdapDirectory(template: LdapTemplate): LdapDirectory {
    const defaults = Object.fromEntries(Object.entries(template).filter(([key, field]) => key !== 'bind-password' && field.default !== null).map(([key, field]) => [key, field.default]))
    return { id: '', 'server-urls': [''], 'bind-dn': '', 'user-search-base': '', 'user-search-filter': '', 'username-attribute': '', 'email-attribute': '', 'plain-ldap': false, 'timeout-seconds': null, ...defaults }
}
export function prepareLdap(directories: LdapDirectory[], originals: LdapDirectory[], translate: (key: string) => string) {
    const errors: Record<string, string> = {}
    const ids = new Set<string>()
    const value = directories.map((directory, index) => {
        const path = `ldap.directories[${index}]`
        for (const key of ldapTextFields) {
            const max = key === 'id' ? 40 : key.endsWith('-attribute') ? 255 : 1024
            if (!directory[key].length || directory[key].length > max) errors[`${path}.${key}`] = translate('settings.ldap.invalidText')
        }
        if (ids.has(directory.id)) errors[`${path}.id`] = translate('settings.ldap.uniqueId')
        ids.add(directory.id)
        if (!directory['server-urls'].length || directory['server-urls'].some(url => {
            try { const parsed = new URL(url); return !['ldap:', 'ldaps:'].includes(parsed.protocol) || !parsed.hostname }
            catch { return true }
        })) errors[`${path}.server-urls`] = translate('settings.ldap.invalidUrl')
        if (!directory['user-search-filter'].includes('{0}')) errors[`${path}.user-search-filter`] = translate('settings.ldap.invalidFilter')
        const timeout = directory['timeout-seconds']
        if (timeout === null || !Number.isInteger(timeout) || timeout < 1 || timeout > 30) errors[`${path}.timeout-seconds`] = translate('settings.ldap.invalidTimeout')
        const original = originals.find(item => item.id === directory.id)
        const password = directory['bind-password']
        if ((!original || JSON.stringify(original['server-urls']) !== JSON.stringify(directory['server-urls'])) && !password) errors[`${path}.bind-password`] = translate('settings.ldap.passwordRequired')
        if (password === '****') errors[`${path}.bind-password`] = translate('settings.masked')
        if (password && password.length > 1024) errors[`${path}.bind-password`] = translate('settings.ldap.invalidText')
        const cleaned = { ...directory }
        if (!password) delete cleaned['bind-password']
        return cleaned
    })
    return { value, errors }
}
