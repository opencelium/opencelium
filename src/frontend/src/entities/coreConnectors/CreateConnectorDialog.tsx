import { useEffect, useState } from 'react'
import { Alert, Button, Form, Input, InputNumber, Modal, Select, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { invokersApi } from '@entities/coreInvokers/api'
import type { InvokerItem } from '@entities/coreInvokers/types'
import { connectorsApi } from './api'
import { cleanProxy, problem, valuesDraft } from './helpers'
import { Failure } from './Feedback'
import { ValuesFields } from './ValuesFields'
import type { InvokerConfig } from './types'
export function CreateConnectorDialog({ onClose, onCreated, onUncertain }: { onClose: () => void; onCreated: (key: string) => void; onUncertain: () => void }) {
    const { t } = useTranslation('auth')
    const [invokers, setInvokers] = useState<InvokerItem[]>([])
    const [invoker, setInvoker] = useState('')
    const [config, setConfig] = useState<InvokerConfig>()
    const [draft, setDraft] = useState(valuesDraft)
    const [name, setName] = useState('')
    const [description, setDescription] = useState('')
    const [timeout, setTimeout] = useState<number | null>(30)
    const [busy, setBusy] = useState(false)
    const [uncertain, setUncertain] = useState(false)
    const [error, setError] = useState<unknown>()
    useEffect(() => { let active = true; void invokersApi.list().then(value => { if (active) setInvokers(value) }).catch(cause => { if (active) setError(cause) }); return () => { active = false } }, [])
    useEffect(() => {
        if (!invoker) return
        let active = true
        void invokersApi.read(invoker).then(value => {
            if (!active) return
            const next = value.value as InvokerConfig
            setConfig(next); setDraft(valuesDraft())
        }).catch(cause => { if (active) setError(cause) })
        return () => { active = false }
    }, [invoker])
    const data = problem(error)
    const fields = Object.fromEntries(data.errors.map(issue => [issue.field ?? `item:${issue.item}`, t(`connectors.problems.${issue.problem}`)]))
    if (data.code === 'connector-name-in-use') fields.name = t('connectors.errors.connector-name-in-use')
    const submit = async () => {
        if (!config || !timeout) return
        setBusy(true); setError(undefined)
        try {
            const values = Object.fromEntries((config.config ?? []).filter(item => item.access !== 'private').flatMap(item => draft.values[item.name] ? [[item.name, draft.values[item.name]]] : []))
            const result = await connectorsApi.create({ name, description: description || null, invoker, timeoutSeconds: timeout, tlsCertificateCheck: draft.tls, proxy: cleanProxy(draft.proxy), values })
            onCreated(result.value.key)
        } catch (cause) { setError(cause); if (problem(cause).code === 'make-failed' || problem(cause).code === 'request-failed') { setUncertain(true); onUncertain() } } finally { setBusy(false) }
    }
    const close = () => {
        if (busy) return
        if (name || description || invoker) Modal.confirm({ title: t('connectors.discard'), okText: t('connectors.discardAction'), cancelText: t('connectors.cancel'), onOk: onClose })
        else onClose()
    }
    return <Modal open title={t('connectors.create')} onCancel={close} footer={null} width={720} maskClosable={false}>
        <Form layout="vertical" onFinish={() => void submit()}>
            <Form.Item label={t('connectors.invoker')} required validateStatus={fields.invoker ? 'error' : undefined} help={fields.invoker}><Select aria-label={t('connectors.invoker')} showSearch optionFilterProp="label" value={invoker || undefined} disabled={busy || uncertain} options={invokers.map(item => ({ value: item.key, label: `${item.name} (${item.owner ?? '—'})` }))} onChange={key => { setConfig(undefined); setError(undefined); setInvoker(key) }} /></Form.Item>
            <Form.Item label={t('connectors.name')} required validateStatus={fields.name ? 'error' : undefined} help={fields.name}><Input aria-label={t('connectors.name')} value={name} maxLength={100} disabled={busy || uncertain} onChange={event => setName(event.target.value)} /></Form.Item>
            <Form.Item label={t('connectors.description')} validateStatus={fields.description ? 'error' : undefined} help={fields.description}><Input.TextArea aria-label={t('connectors.description')} value={description} maxLength={1000} disabled={busy || uncertain} onChange={event => setDescription(event.target.value)} /></Form.Item>
            <Form.Item label={t('connectors.timeout')} validateStatus={fields.timeoutSeconds ? 'error' : undefined} help={fields.timeoutSeconds}><InputNumber aria-label={t('connectors.timeout')} min={1} max={300} precision={0} value={timeout} disabled={busy || uncertain} onChange={setTimeout} /></Form.Item>
            {config?.hint && <Typography.Paragraph>{config.hint}</Typography.Paragraph>}
            {config && <ValuesFields items={config.config ?? []} draft={draft} onChange={setDraft} disabled={busy || uncertain} errors={fields} />}
            <Failure error={error} />
            {uncertain && <Alert type="warning" title={t('connectors.uncertainCreate')} action={<Button onClick={onClose}>{t('connectors.back')}</Button>} />}
            <Button style={{ marginTop: 16 }} type="primary" htmlType="submit" loading={busy} disabled={!config || !name.trim() || !timeout || uncertain}>{t('connectors.create')}</Button>
        </Form>
    </Modal>
}
