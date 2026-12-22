import { useEffect, useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { Alert, Button, Card, Descriptions, Form, Input, InputNumber, Modal, Space, Spin, Tabs, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useAuth } from '@features/auth/useAuth'
import { invokersApi } from '@entities/coreInvokers/api'
import { connectorsApi } from './api'
import { Failure, TestFeedback } from './Feedback'
import { problem, valuesDraft, valuesPatch } from './helpers'
import { ValuesFields } from './ValuesFields'
import { ConnectorAccessDialog } from './ConnectorAccessDialog'
import { can } from './types'
import type { AccessLevel, InvokerConfig, Revision, TestResult } from './types'
export default function CoreConnectorDetailPage() {
    const { key = '' } = useParams()
    return <Detail key={key} connectorKey={key} />
}
function Detail({ connectorKey }: { connectorKey: string }) {
    const { t } = useTranslation('auth')
    const { user, normalizedUser } = useAuth()
    const navigate = useNavigate()
    const [revision, setRevision] = useState<Revision>()
    const [loadedAccess, setAccess] = useState<AccessLevel>()
    const access = loadedAccess ?? (revision && normalizedUser?.roles.includes('ADMIN') ? 'admin' : undefined)
    const [config, setConfig] = useState<InvokerConfig>()
    const [configError, setConfigError] = useState<unknown>()
    const [configGeneration, setConfigGeneration] = useState(0)
    const [name, setName] = useState('')
    const [description, setDescription] = useState('')
    const [timeout, setTimeout] = useState<number | null>(30)
    const [draft, setDraft] = useState(valuesDraft)
    const [tab, setTab] = useState('metadata')
    const [error, setError] = useState<unknown>()
    const [busy, setBusy] = useState(false)
    const [testing, setTesting] = useState(false)
    const [result, setResult] = useState<TestResult>()
    const [noTest, setNoTest] = useState(false)
    const [acl, setAcl] = useState(false)
    const adopt = (next: Revision) => {
        setRevision(next); setName(next.value.name); setDescription(next.value.description ?? ''); setTimeout(next.value.timeoutSeconds); setDraft(valuesDraft(next.value)); setResult(undefined)
    }
    useEffect(() => {
        let active = true
        void Promise.all([connectorsApi.read(connectorKey), connectorsApi.list()]).then(([value, list]) => {
            if (!active) return
            adopt(value); setAccess(list.find(item => item.key === connectorKey)?.access)
        }).catch(cause => { if (active) setError(cause) })
        return () => { active = false }
    }, [connectorKey])
    const invokerKey = revision?.value.invoker
    useEffect(() => {
        if (!invokerKey) return
        let active = true
        void invokersApi.read(invokerKey).then(value => { if (active) { setConfig(value.value as InvokerConfig); setConfigError(undefined) } }).catch(cause => { if (active) { setConfig(undefined); setConfigError(cause) } })
        return () => { active = false }
    }, [invokerKey, configGeneration])
    const metadata = revision ? { ...(name !== revision.value.name ? { name } : {}), ...(description !== (revision.value.description ?? '') ? { description: description || null } : {}), ...(timeout !== revision.value.timeoutSeconds ? { timeoutSeconds: timeout } : {}) } : {}
    const patch = revision ? valuesPatch(revision.value, draft, config?.config ?? []) : {}
    const dirty = Object.keys(metadata).length > 0 || Object.keys(patch).length > 0 || JSON.stringify(draft) !== JSON.stringify(valuesDraft(revision?.value))
    useEffect(() => {
        const warn = (event: BeforeUnloadEvent) => { if (dirty) event.preventDefault() }
        window.addEventListener('beforeunload', warn)
        return () => window.removeEventListener('beforeunload', warn)
    }, [dirty])
    const discard = (action: () => void) => {
        if (!dirty) action()
        else Modal.confirm({ title: t('connectors.discard'), okText: t('connectors.discardAction'), cancelText: t('connectors.cancel'), onOk: action })
    }
    const reload = async () => {
        setBusy(true); setError(undefined)
        try { adopt(await connectorsApi.read(connectorKey)); setConfigGeneration(value => value + 1); setNoTest(false); const list = await connectorsApi.list(); setAccess(list.find(item => item.key === connectorKey)?.access) } catch (cause) { setError(cause) } finally { setBusy(false) }
    }
    const save = async () => {
        if (!revision) return
        setBusy(true); setError(undefined)
        try { adopt(tab === 'metadata' ? await connectorsApi.patch(connectorKey, metadata, revision.etag) : await connectorsApi.values(connectorKey, patch, revision.etag)); setNoTest(false) }
        catch (cause) { setError(cause) } finally { setBusy(false) }
    }
    const test = async () => {
        setTesting(true); setError(undefined)
        try {
            const next = await connectorsApi.test(connectorKey)
            setResult(next)
            const read = await connectorsApi.read(connectorKey)
            adopt(read); setResult(next)
        } catch (cause) { setError(cause); if (problem(cause).code === 'no-test-operation') setNoTest(true) } finally { setTesting(false) }
    }
    const data = problem(error)
    const conflict = ['revision-mismatch', 'revision-required'].includes(data.code)
    const fields = Object.fromEntries(data.errors.map(issue => [issue.field ?? `item:${issue.item}`, t(`connectors.problems.${issue.problem}`)]))
    if (data.code === 'connector-name-in-use') fields.name = t('connectors.errors.connector-name-in-use')
    const field = (key: string) => ({ validateStatus: fields[key] ? 'error' as const : undefined, help: fields[key] })
    const disabled = busy || testing || !can(access, 'edit')
    const username = user?.username
    return <>
        <Space wrap style={{ marginBottom: 16 }}><Button disabled={busy || testing} onClick={() => discard(() => navigate('/connectors'))}>{t('connectors.back')}</Button><Button disabled={busy || testing} onClick={() => discard(() => void reload())}>{t('connectors.reload')}</Button>{can(access, 'admin') && <Button disabled={busy || testing} onClick={() => setAcl(true)}>{t('connectors.access')}</Button>}</Space>
        <Failure error={error} />
        {conflict && <Alert type="warning" showIcon title={t('connectors.conflict')} action={<Button disabled={busy} onClick={() => discard(() => void reload())}>{t('connectors.reload')}</Button>} />}
        {!revision ? (!error && <Spin />) : <>
            <Typography.Title level={3}>{revision.value.name}</Typography.Title>
            <Descriptions size="small" column={2} items={[
                { key: 'owner', label: t('connectors.owner'), children: revision.value.owner ?? '—' },
                { key: 'access', label: t('connectors.access'), children: access && t(`connectors.levels.${access}`) },
                { key: 'invoker', label: t('connectors.invoker'), children: revision.value.invoker },
                { key: 'session', label: t('connectors.session'), children: <>{t(`connectors.sessions.${revision.value.session.status}`)} {revision.value.session.expiresAt && new Date(revision.value.session.expiresAt).toLocaleString()}</> },
            ]} />
            {revision.value.missing.length > 0 && <Alert type="warning" showIcon title={t('connectors.missingValues')} description={revision.value.missing.join(', ')} />}
            <Card style={{ marginTop: 16, maxWidth: 900 }}>
                <Tabs activeKey={tab} onChange={next => discard(() => { adopt(revision); setError(undefined); setTab(next) })} items={[{ key: 'metadata', label: t('connectors.metadata') }, { key: 'values', label: t('connectors.values') }]} />
                <Form layout="vertical" onFinish={() => void save()}>
                    {tab === 'metadata' ? <>
                        <Form.Item label={t('connectors.name')} required {...field('name')}><Input aria-label={t('connectors.name')} value={name} disabled={disabled} maxLength={100} onChange={event => setName(event.target.value)} /></Form.Item>
                        <Form.Item label={t('connectors.description')} {...field('description')}><Input.TextArea aria-label={t('connectors.description')} value={description} disabled={disabled} maxLength={1000} onChange={event => setDescription(event.target.value)} /></Form.Item>
                        <Form.Item label={t('connectors.timeout')} {...field('timeoutSeconds')}><InputNumber aria-label={t('connectors.timeout')} value={timeout} disabled={disabled} min={1} max={300} precision={0} onChange={setTimeout} /></Form.Item>
                    </> : <>
                        {configError && <><Alert type="warning" title={t('connectors.invokerUnavailable')} /><Failure error={configError} /></>}
                        {config?.hint && <Typography.Paragraph>{config.hint}</Typography.Paragraph>}
                        <Typography.Paragraph>{t('connectors.addresses')}: {revision.value.addresses.join(', ') || '—'}</Typography.Paragraph>
                        {config ? <ValuesFields items={config.config ?? []} draft={draft} onChange={setDraft} disabled={disabled} editing nonOwner={revision.value.owner !== username} errors={fields} /> : <Descriptions column={1} items={Object.entries(revision.value.values).map(([key, value]) => ({ key, label: key, children: value }))} />}
                    </>}
                    {can(access, 'edit') && <Button type="primary" htmlType="submit" loading={busy} disabled={disabled || conflict || !dirty || (tab === 'metadata' ? !name.trim() : !config || !Object.keys(patch).length)}>{t('connectors.save')}</Button>}
                </Form>
            </Card>
            <Card title={t('connectors.test')} style={{ marginTop: 16 }}>
                <TestFeedback value={result ?? revision.value.test} />
                {can(access, 'execute') && <Button style={{ marginTop: 16 }} loading={testing} disabled={busy || testing || dirty || noTest || (!!config && !config.test)} onClick={() => void test()}>{t('connectors.test')}</Button>}
                {(noTest || (!!config && !config.test)) && <Typography.Paragraph>{t('connectors.errors.no-test-operation')}</Typography.Paragraph>}
                {dirty && <Typography.Paragraph>{t('connectors.saveBeforeTest')}</Typography.Paragraph>}
            </Card>
        </>}
        {acl && <ConnectorAccessDialog connectorKey={connectorKey} onClose={() => { setAcl(false); void connectorsApi.list().then(list => setAccess(list.find(item => item.key === connectorKey)?.access)).catch(setError) }} />}
    </>
}
