import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { Alert, Button, Card, Form, Input, Modal, Select, Space, Spin, Tabs, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { invokersApi, saveDownload } from './api'
import { Failure, Issues } from './Feedback'
import { metadataErrors, metadataFields as metadata, metadataPatch, problem } from './helpers'
import { CoreInvokerIcon } from './CoreInvokerIcon'
import { InvokerAccessDialog } from './InvokerAccessDialog'
import { can } from './types'
import type { InvokerForm, InvokerItem, JsonObject, Revision } from './types'
const stringify = (value: unknown) => JSON.stringify(value, null, 2)
function object(text: string): JsonObject {
    const value: unknown = JSON.parse(text)
    if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error('object-required')
    return value as JsonObject
}
export default function CoreInvokerDetailPage() {
    const { key = '' } = useParams()
    return <InvokerDetail key={key} invokerKey={key} />
}
function InvokerDetail({ invokerKey: key }: { invokerKey: string }) {
    const { t } = useTranslation('auth')
    const [read, setRead] = useState<Revision<InvokerForm>>()
    const [item, setItem] = useState<InvokerItem>()
    const [draft, setDraft] = useState<Record<string, string>>({})
    const [text, setText] = useState('')
    const [operationId, setOperationId] = useState('')
    const [operationText, setOperationText] = useState('')
    const [mode, setMode] = useState('metadata')
    const [dirty, setDirty] = useState(false)
    const [busy, setBusy] = useState(false)
    const [error, setError] = useState<unknown>()
    const [parseError, setParseError] = useState(false)
    const [accessOpen, setAccessOpen] = useState(false)
    const sequence = useRef(0)
    const install = useCallback((next: Revision<InvokerForm>) => {
        setRead(next); setDraft(Object.fromEntries(metadata.map(field => [field, field === 'tags' ? (next.value.tags ?? []).join('\n') : String(next.value[field] ?? '')])))
        setText(stringify(next.value)); setOperationId(next.value.operations?.[0]?.id ?? ''); setOperationText(stringify(next.value.operations?.[0] ?? {})); setDirty(false); setParseError(false)
    }, [])
    const load = useCallback(async () => {
        const current = ++sequence.current
        setBusy(true); setError(undefined)
        try {
            const [next, list] = await Promise.all([invokersApi.read(key), invokersApi.list()])
            if (current === sequence.current) { install(next); setItem(list.find(entry => entry.key === key)) }
        } catch (cause) { if (current === sequence.current) setError(cause) }
        finally { if (current === sequence.current) setBusy(false) }
    }, [key, install])
    const invalidate = useCallback(() => { sequence.current++ }, [])
    useEffect(() => { let active = true; queueMicrotask(() => { if (active) void load() }); return () => { active = false; invalidate() } }, [load, invalidate])
    useEffect(() => {
        if (!dirty) return
        const leave = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = '' }
        window.addEventListener('beforeunload', leave)
        return () => window.removeEventListener('beforeunload', leave)
    }, [dirty])
    const confirmDiscard = (action: () => void) => {
        if (!dirty) action()
        else Modal.confirm({ title: t('invokers.discard'), content: t('invokers.discardHelp'), okText: t('invokers.discardAction'), cancelText: t('invokers.cancel'), onOk: action })
    }
    const perform = async (action: () => Promise<void>) => {
        setBusy(true); setError(undefined)
        try { await action() } catch (cause) { setError(cause) } finally { setBusy(false) }
    }
    const save = async () => {
        if (!read || !can(item?.access, 'edit')) return
        let body: JsonObject
        try {
            body = mode === 'metadata' ? metadataPatch(read.value, draft) : object(mode === 'json' ? text : operationText)
            if (mode === 'metadata' && !Object.keys(body).length) { setDirty(false); return }
            setParseError(false)
        } catch { setParseError(true); return }
        await perform(async () => {
            if (mode === 'metadata') install(await invokersApi.patch(key, body, read.etag))
            else if (mode === 'json') install(await invokersApi.replace(key, body as InvokerForm, read.etag))
            else {
                const next = await invokersApi.operation(key, operationId, body, read.etag)
                install({ etag: next.etag, value: { ...read.value, operations: read.value.operations?.map(operation => operation.id === operationId ? next.value as JsonObject & { id: string } : operation) } })
                setOperationId(operationId); setOperationText(stringify(next.value))
            }
            const list = await invokersApi.list(); setItem(list.find(entry => entry.key === key))
        })
    }
    const refreshIcon = async () => { const list = await invokersApi.list(); setItem(list.find(entry => entry.key === key)) }
    const conflict = ['revision-mismatch', 'revision-required'].includes(problem(error).code)
    const errors = metadataErrors(error)
    const nameConflict = problem(error).code === 'invoker-name-in-use'
    const editable = can(item?.access, 'edit')
    if (!read) return <Space orientation="vertical"><Link to="/invokers">{t('invokers.back')}</Link>{busy ? <Spin /> : <><Failure error={error} /><Button onClick={() => void load()}>{t('invokers.reload')}</Button></>}</Space>
    return <Card title={<Space><CoreInvokerIcon invokerKey={key} fingerprint={item?.icon ?? null} /><span>{read.value.name}</span></Space>}>
        <Space orientation="vertical" size="middle" style={{ width: '100%' }}>
            <Link to="/invokers" onClick={event => { if (dirty) { event.preventDefault(); confirmDiscard(() => { window.location.assign('/invokers') }) } }}>{t('invokers.back')}</Link>
            <Typography.Text>{t('invokers.owner')}: {item?.owner ?? '—'} · {t('invokers.access')}: {item ? t(`invokers.levels.${item.access}`) : '—'}</Typography.Text>
            <Space wrap>
                <Button disabled={busy} onClick={() => confirmDiscard(() => void load())}>{t('invokers.reload')}</Button>
                <Button disabled={busy} onClick={() => void perform(async () => saveDownload(await invokersApi.download({ keys: [key] })))}>{t('invokers.download')}</Button>
                {can(item?.access, 'admin') && <Button disabled={busy} onClick={() => setAccessOpen(true)}>{t('invokers.access')}</Button>}
            </Space>
            {conflict && <Alert type="warning" title={t('invokers.errors.revision-mismatch')} description={t('invokers.conflictHelp')} action={<Button disabled={busy} onClick={() => confirmDiscard(() => void load())}>{t('invokers.reload')}</Button>} />}
            <Failure error={error} />
            {parseError && <Alert type="error" title={t('invokers.invalidJson')} />}
            {editable && <Space wrap>
                <label>{t('invokers.uploadIcon')} <input type="file" aria-label={t('invokers.uploadIcon')} accept="image/png,image/jpeg" disabled={busy} onChange={event => { const file = event.target.files?.[0]; event.target.value = ''; if (file) void perform(async () => { await invokersApi.uploadIcon(key, file); await refreshIcon() }) }} /></label>
                <Button disabled={busy || !item?.icon} onClick={() => void perform(async () => { await invokersApi.removeIcon(key); await refreshIcon() })}>{t('invokers.removeIcon')}</Button>
            </Space>}
            <Tabs activeKey={mode} onChange={next => confirmDiscard(() => { install(read); setMode(next); setError(undefined) })} items={[
                { key: 'metadata', label: t('invokers.metadata'), children: <Form layout="vertical" onFinish={() => void save()}>
                    {metadata.map(field => <Form.Item key={field} label={t(`invokers.${field}`)} validateStatus={errors.fields[field] || (field === 'name' && nameConflict) ? 'error' : undefined} help={field === 'name' && nameConflict ? t('invokers.errors.invoker-name-in-use') : errors.fields[field] ?? (field === 'tags' ? t('invokers.tagsHelp') : undefined)}>
                        <Input.TextArea aria-label={t(`invokers.${field}`)} autoSize={{ minRows: field === 'name' ? 1 : 2, maxRows: 10 }} value={draft[field]} disabled={!editable || busy} onChange={event => { setDraft(previous => ({ ...previous, [field]: event.target.value })); setDirty(true) }} />
                    </Form.Item>)}
                </Form> },
                { key: 'json', label: t('invokers.json'), children: <Input.TextArea aria-label={t('invokers.json')} value={text} disabled={!editable || busy} rows={24} spellCheck={false} style={{ fontFamily: 'monospace' }} onChange={event => { setText(event.target.value); setDirty(true) }} /> },
                { key: 'operation', label: t('invokers.operation'), children: <Space orientation="vertical" style={{ width: '100%' }}>
                    <Select aria-label={t('invokers.operation')} value={operationId || undefined} disabled={busy} style={{ minWidth: 240 }} options={read.value.operations?.map(operation => ({ value: operation.id, label: operation.id }))} onChange={id => confirmDiscard(() => { setOperationId(id); setOperationText(stringify(read.value.operations?.find(operation => operation.id === id))); setDirty(false) })} />
                    <Input.TextArea aria-label={t('invokers.operationJson')} rows={20} value={operationText} disabled={!editable || busy || !operationId} spellCheck={false} style={{ fontFamily: 'monospace' }} onChange={event => { setOperationText(event.target.value); setDirty(true) }} />
                    <Issues items={errors.other} />
                </Space> },
            ]} />
            {editable && <Button aria-label={t('invokers.save')} type="primary" loading={busy} disabled={!dirty || conflict || (mode === 'operation' && !operationId)} onClick={() => void save()}>{t('invokers.save')}</Button>}
        </Space>
        {accessOpen && <InvokerAccessDialog invokerKey={key} onClose={() => { setAccessOpen(false); void invokersApi.list().then(list => setItem(list.find(entry => entry.key === key))).catch(setError) }} />}
    </Card>
}
