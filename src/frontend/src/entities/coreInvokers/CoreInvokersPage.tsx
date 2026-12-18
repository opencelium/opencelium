import { useCallback, useEffect, useRef, useState } from 'react'
import { Link } from 'react-router-dom'
import { Button, Card, Checkbox, Input, Modal, Space, Table, Tag, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useAuth } from '@features/auth/useAuth'
import { invokersApi, saveDownload } from './api'
import { Failure } from './Feedback'
import { CoreInvokerIcon } from './CoreInvokerIcon'
import { InvokerAccessDialog } from './InvokerAccessDialog'
import { InvokerFilesDialog } from './InvokerFilesDialog'
import { can } from './types'
import type { InvokerItem } from './types'
export default function CoreInvokersPage() {
    const { t } = useTranslation('auth')
    const { normalizedUser } = useAuth()
    const admin = normalizedUser?.roles.includes('ADMIN') === true
    const [items, setItems] = useState<InvokerItem[]>([])
    const [all, setAll] = useState(false)
    const [busy, setBusy] = useState(false)
    const [error, setError] = useState<unknown>()
    const [query, setQuery] = useState('')
    const [selected, setSelected] = useState<string[]>([])
    const [filesMode, setFilesMode] = useState<'upload' | 'check'>()
    const [accessKey, setAccessKey] = useState<string>()
    const [deleting, setDeleting] = useState<string[]>()
    const sequence = useRef(0)
    const load = useCallback(async () => {
        const current = ++sequence.current
        setBusy(true); setError(undefined)
        try { const result = await invokersApi.list(admin && all); if (current === sequence.current) { setItems(result); setSelected(previous => previous.filter(key => result.some(item => item.key === key))) } }
        catch (cause) { if (current === sequence.current) setError(cause) }
        finally { if (current === sequence.current) setBusy(false) }
    }, [all, admin])
    const invalidate = useCallback(() => { sequence.current++ }, [])
    useEffect(() => { let active = true; queueMicrotask(() => { if (active) void load() }); return () => { active = false; invalidate() } }, [load, invalidate])
    const perform = async (action: () => Promise<void>) => {
        setBusy(true); setError(undefined)
        try { await action() } catch (cause) { setError(cause) } finally { setBusy(false) }
    }
    const names = Object.fromEntries(items.map(item => [item.key, item.name]))
    const visible = items.filter(item => `${item.name} ${item.description ?? ''} ${item.tags.join(' ')}`.toLowerCase().includes(query.toLowerCase()))
    return <Card title={t('invokers.title')}>
        <Space orientation="vertical" style={{ width: '100%' }} size="middle">
            <Space wrap>
                <Button type="primary" disabled={busy} onClick={() => setFilesMode('upload')}>{t('invokers.upload')}</Button>
                <Button onClick={() => setFilesMode('check')}>{t('invokers.check')}</Button>
                <Button disabled={busy} onClick={() => void load()}>{t('invokers.reload')}</Button>
                <Button disabled={busy || !selected.length || selected.length > 100} onClick={() => void perform(async () => saveDownload(await invokersApi.download({ keys: selected })))}>{t('invokers.downloadSelected')}</Button>
                <Button disabled={busy} onClick={() => void perform(async () => saveDownload(await invokersApi.download({ all: true })))}>{t('invokers.downloadAll')}</Button>
                <Button danger disabled={busy || !selected.length || selected.length > 100 || selected.some(key => !can(items.find(item => item.key === key)?.access, 'delete'))} onClick={() => setDeleting(selected)}>{t('invokers.deleteSelected')}</Button>
                {admin && <Checkbox checked={all} disabled={busy} onChange={event => { setSelected([]); setAll(event.target.checked) }}>{t('invokers.all')}</Checkbox>}
            </Space>
            <Input.Search aria-label={t('invokers.search')} placeholder={t('invokers.search')} value={query} onChange={event => setQuery(event.target.value)} allowClear />
            <Failure error={error} names={names} />
            <Table<InvokerItem> rowKey="key" dataSource={visible} loading={busy} scroll={{ x: 1000 }} rowSelection={{ selectedRowKeys: selected, onChange: keys => setSelected(keys.map(String)), getCheckboxProps: () => ({ disabled: busy }) }} columns={[
                { title: t('invokers.icon'), width: 70, render: (_, item) => <CoreInvokerIcon invokerKey={item.key} fingerprint={item.icon} /> },
                { title: t('invokers.name'), dataIndex: 'name', render: (_, item) => <Link to={`/invokers/${encodeURIComponent(item.key)}`}>{item.name}</Link> },
                { title: t('invokers.description'), dataIndex: 'description' },
                { title: t('invokers.tags'), render: (_, item) => item.tags.map(tag => <Tag key={tag}>{tag}</Tag>) },
                { title: t('invokers.operations'), dataIndex: 'operations' },
                { title: t('invokers.owner'), dataIndex: 'owner' },
                { title: t('invokers.access'), render: (_, item) => t(`invokers.levels.${item.access}`) },
                { title: t('invokers.actions'), render: (_, item) => <Space wrap>
                    <Button disabled={busy} onClick={() => void perform(async () => saveDownload(await invokersApi.download({ keys: [item.key] })))}>{t('invokers.download')}</Button>
                    {can(item.access, 'delete') && <Button danger disabled={busy} onClick={() => setDeleting([item.key])}>{t('invokers.delete')}</Button>}
                    {can(item.access, 'admin') && <Button onClick={() => setAccessKey(item.key)}>{t('invokers.access')}</Button>}
                </Space> },
            ]} />
        </Space>
        {filesMode && <InvokerFilesDialog mode={filesMode} onClose={() => setFilesMode(undefined)} onUploaded={() => void load()} />}
        {accessKey && <InvokerAccessDialog invokerKey={accessKey} onClose={() => { setAccessKey(undefined); void load() }} />}
        <Modal open={!!deleting} title={t('invokers.confirmDelete')} onCancel={() => { if (!busy) setDeleting(undefined) }} confirmLoading={busy} okButtonProps={{ danger: true }} okText={t('invokers.delete')} cancelText={t('invokers.cancel')} onOk={() => void perform(async () => {
            if (!deleting) return
            if (deleting.length === 1) await invokersApi.remove(deleting[0]); else await invokersApi.removeMany(deleting)
            setDeleting(undefined); setSelected([]); await load()
        })}>
            <Typography.Paragraph>{t('invokers.deleteWarning')}</Typography.Paragraph>
            <ul>{deleting?.map(key => <li key={key}>{names[key] ?? key}</li>)}</ul>
            <Failure error={error} names={names} />
        </Modal>
    </Card>
}
