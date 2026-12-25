import { useEffect, useState } from 'react'
import { Alert, Button, Checkbox, Form, Input, Modal, Select, Spin } from 'antd'
import { useTranslation } from 'react-i18next'
import { can } from '@entities/coreConnectors/types'
import { ApiFetchError } from '@shared/api/apiFetch'
import { variablesApi as api, type Revision, type Workflow } from './api'
import { draft, prepare, toggleSecret, type Draft } from './form'
import { Failure } from './Failure'

type Props = { itemKey?: string; close: () => void; refresh: () => void }
export function VariableDialog({ itemKey, close, refresh }: Props) {
    const { t } = useTranslation('auth')
    const [original, setOriginal] = useState<Revision>()
    const [data, setData] = useState(draft())
    const [options, setOptions] = useState<Workflow[]>([])
    const [workflowError, setWorkflowError] = useState(false)
    const [error, setError] = useState<unknown>()
    const [busy, setBusy] = useState(false)
    const [stale, setStale] = useState(false)
    const [validation, setValidation] = useState('')
    useEffect(() => {
        let active = true
        if (itemKey)
            void api
                .read(itemKey)
                .then((result) => {
                    if (active) {
                        setOriginal(result)
                        setData(draft(result.item))
                    }
                })
                .catch((e) => {
                    if (active) setError(e)
                })
        void api
            .workflows()
            .then((rows) => {
                if (active) setOptions(rows)
            })
            .catch(() => {
                if (active) setWorkflowError(true)
            })
        return () => {
            active = false
        }
    }, [itemKey])
    const update = (changes: Partial<Draft>) => {
        setData({ ...data, ...changes })
        setValidation('')
        setError(undefined)
        setStale(false)
    }
    const readOnly = !!itemKey && !can(original?.item.access, 'edit')
    const save = async () => {
        if (readOnly || busy) return
        const body = prepare(data, original?.item)
        if (typeof body === 'string') {
            setValidation(body)
            return
        }
        if (!Object.keys(body).length) {
            close()
            return
        }
        setBusy(true)
        setError(undefined)
        try {
            await api.save(body, original)
            refresh()
            close()
        } catch (e) {
            if (itemKey && e instanceof ApiFetchError && (e.status === 412 || e.code === 'change-failed')) {
                setStale(e.status === 412)
                setOriginal(undefined)
                refresh()
                try {
                    const fresh = await api.read(itemKey)
                    setOriginal(fresh)
                    setData(draft(fresh.item))
                    if (e.status !== 412) setError(e)
                } catch (reason) {
                    setError(reason)
                }
            } else setError(e)
        } finally {
            setBusy(false)
        }
    }
    const ready = !itemKey || !!original
    return (
        <Modal
            open
            width={620}
            title={!itemKey ? t('variables.create') : (original?.item.name ?? t('variables.title'))}
            onCancel={() => {
                if (!busy) close()
            }}
            footer={
                <>
                    <Button disabled={busy} onClick={close}>
                        {t(readOnly ? 'connectors.close' : 'connectors.cancel')}
                    </Button>
                    {!readOnly && (
                        <Button type="primary" loading={busy} onClick={save}>
                            {t('connectors.save')}
                        </Button>
                    )}
                </>
            }
        >
            {stale && <Alert showIcon type="warning" title={t('variables.stale')} />}
            {!ready && !error && <Spin />}
            {ready && (
                <Form layout="vertical" disabled={busy || readOnly} onFinish={save}>
                    <Form.Item label={t('connectors.name')} htmlFor="var-name" required>
                        <Input id="var-name" maxLength={100} value={data.name} onChange={(e) => update({ name: e.target.value })} />
                    </Form.Item>
                    <Form.Item>
                        <Checkbox checked={data.secret} onChange={() => update(toggleSecret(data))}>
                            {t('variables.secret')}
                        </Checkbox>
                    </Form.Item>
                    <Form.Item
                        label={t('variables.value')}
                        htmlFor="var-value"
                        extra={data.secret && original?.item.secret && !readOnly ? t('connectors.keepSecret') : undefined}
                    >
                        {data.secret ? (
                            <Input.Password
                                id="var-value"
                                autoComplete="new-password"
                                placeholder={original?.item.secret ? '****' : ''}
                                value={data.value}
                                onChange={(e) => update({ value: e.target.value })}
                            />
                        ) : (
                            <>
                                <Input.TextArea
                                    id="var-value"
                                    autoSize={{ minRows: 2, maxRows: 10 }}
                                    value={data.value}
                                    onChange={(e) => update({ value: e.target.value })}
                                />
                                <Checkbox checked={data.json} onChange={(e) => update({ json: e.target.checked })}>
                                    JSON
                                </Checkbox>
                            </>
                        )}
                    </Form.Item>
                    {data.secret && (
                        <Form.Item
                            required
                            label={t('connectors.addresses')}
                            htmlFor="var-addresses"
                            extra={t('variables.addressHelp')}
                        >
                            <Select
                                id="var-addresses"
                                mode="tags"
                                tokenSeparators={[',', ' ']}
                                value={data.addresses}
                                onChange={(addresses) => update({ addresses })}
                                placeholder="https://chat.example.com"
                            />
                        </Form.Item>
                    )}
                    <Form.Item label={t('connectors.description')} htmlFor="var-description">
                        <Input.TextArea
                            id="var-description"
                            maxLength={1000}
                            value={data.description}
                            onChange={(e) => update({ description: e.target.value })}
                        />
                    </Form.Item>
                    <Form.Item
                        label={t('variables.workflows')}
                        htmlFor="var-workflows"
                        extra={workflowError ? t('variables.workflowError') : t('variables.limit')}
                    >
                        <Select
                            id="var-workflows"
                            mode="multiple"
                            allowClear
                            showSearch={{ optionFilterProp: 'label' }}
                            placeholder={t('variables.unlimited')}
                            value={data.workflows}
                            onChange={(workflows) => update({ workflows })}
                            options={options.map((w) => ({ value: w.key, label: w.name }))}
                        />
                    </Form.Item>
                </Form>
            )}
            {validation && <Alert showIcon type="error" title={t(`variables.${validation}`)} />}
            <Failure error={error} />
        </Modal>
    )
}
