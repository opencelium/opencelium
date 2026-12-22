import { Alert, Space, Table, Tag, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { problem } from './helpers'
import type { TestResult, TestStep } from './types'
export function Failure({ error, names = {} }: { error: unknown; names?: Record<string, string> }) {
    const { t } = useTranslation('auth')
    if (!error) return null
    const data = problem(error)
    return <Alert type="error" showIcon title={t(`connectors.errors.${data.code}`, { defaultValue: t('connectors.errors.request-failed') })} description={<>
        {data.keys.length > 0 && <ul>{data.keys.map(key => <li key={key}>{names[key] ?? key} <Typography.Text code>{key}</Typography.Text></li>)}</ul>}
        {data.errors.length > 0 && <ul>{data.errors.map((issue, index) => <li key={index}><Typography.Text code>{issue.field ?? issue.item}</Typography.Text>: {t(`connectors.problems.${issue.problem}`)}</li>)}</ul>}
        {data.missing.length > 0 && <ul>{data.missing.map(item => <li key={item}>{item}</li>)}</ul>}{data.address && <Typography.Text code>{data.address}</Typography.Text>}
    </>} />
}
export function TestStatus({ value }: { value: TestResult }) {
    const { t } = useTranslation('auth')
    return <Tag color={{ 'not-tested': 'default', ok: 'success', 'auth-failed': 'warning', down: 'error' }[value.status]}>{t(`connectors.statuses.${value.status}`)}</Tag>
}
export function TestFeedback({ value }: { value: TestResult }) {
    const { t } = useTranslation('auth')
    return <Space orientation="vertical" style={{ width: '100%' }}>
        <Space wrap><TestStatus value={value} />{value.testedAt && <Typography.Text>{new Date(value.testedAt).toLocaleString()}</Typography.Text>}{value.statusCode != null && <Typography.Text>HTTP {value.statusCode}</Typography.Text>}</Space>
        {value.reason && <Typography.Text>{t(`connectors.reasons.${value.reason}`, { defaultValue: value.reason })}</Typography.Text>}
        {value.step && <Typography.Text>{t('connectors.step')}: {value.step}</Typography.Text>}
        {value.message && <Typography.Paragraph>{value.message}</Typography.Paragraph>}
        {value.steps && <Table<TestStep> size="small" rowKey={(_, index) => String(index)} dataSource={value.steps} pagination={false} scroll={{ x: true }} columns={[
            { title: t('connectors.step'), render: (_, step) => `${step.name ?? step.id} (${step.kind})` },
            { title: t('connectors.outcome'), render: (_, step) => t(`connectors.outcomes.${step.outcome}`) },
            { title: 'HTTP', dataIndex: 'statusCode' }, { title: t('connectors.duration'), dataIndex: 'durationMs' },
            { title: t('connectors.details'), render: (_, step) => <>{step.reason && t(`connectors.reasons.${step.reason}`, { defaultValue: step.reason })} {step.message}</> },
        ]} />}
    </Space>
}
