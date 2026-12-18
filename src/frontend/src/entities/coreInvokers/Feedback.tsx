import { Alert, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { problem } from './helpers'
import type { Issue } from './types'
export function Issues({ items }: { items?: Issue[] }) {
    const { t } = useTranslation('auth')
    return items?.length ? <ul>{items.map((item, index) => <li key={index}>
        {item.line != null && <Typography.Text>{t('invokers.line', { line: item.line })} · </Typography.Text>}
        {item.path && <Typography.Text code>{item.path}</Typography.Text>} {item.message} <Typography.Text type="secondary">({item.code})</Typography.Text>
    </li>)}</ul> : null
}
export function Failure({ error, names = {} }: { error: unknown; names?: Record<string, string> }) {
    const { t } = useTranslation('auth')
    if (!error) return null
    const data = problem(error)
    return <Alert type="error" showIcon title={t(`invokers.errors.${data.code}`, { defaultValue: t('invokers.errors.request-failed') })}
        description={<>{data.keys.length > 0 && <ul>{data.keys.map(key => <li key={key}>{names[key] ?? key} <Typography.Text code>{key}</Typography.Text></li>)}</ul>}<Issues items={data.errors} /></>} />
}
