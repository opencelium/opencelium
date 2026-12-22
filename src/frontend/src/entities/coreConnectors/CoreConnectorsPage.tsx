import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Checkbox, Input, Modal, Space, Table, Typography } from 'antd'
import { Link, useNavigate } from 'react-router-dom'
import { useTranslation } from 'react-i18next'
import { useAuth } from '@features/auth/useAuth'
import { invokersApi } from '@entities/coreInvokers/api'
import { connectorsApi } from './api'
import { Failure, TestStatus } from './Feedback'
import { can } from './types'
import type { ConnectorItem } from './types'
import { CreateConnectorDialog } from './CreateConnectorDialog'
import { ConnectorAccessDialog } from './ConnectorAccessDialog'
export default function CoreConnectorsPage() {
    const { t } = useTranslation('auth')
    const { normalizedUser } = useAuth()
    const navigate = useNavigate()
    const [items, setItems] = useState<ConnectorItem[]>([])
    const [invokers, setInvokers] = useState<Record<string, string>>({})
    const [all, setAll] = useState(false)
    const [search, setSearch] = useState('')
    const [selected, setSelected] = useState<React.Key[]>([])
    const [loading, setLoading] = useState(false)
    const [error, setError] = useState<unknown>()
    const [creating, setCreating] = useState(false)
    const [access, setAccess] = useState<string>()
    const [deleting, setDeleting] = useState<ConnectorItem[]>()
    const [deleteError, setDeleteError] = useState<unknown>()
    const [busy, setBusy] = useState(false)
    const sequence = useRef<symbol>(Symbol())
    const admin = normalizedUser?.roles.includes('ADMIN') === true
    const load = useCallback(async () => {
        const current = Symbol(); sequence.current = current
        setLoading(true); setError(undefined)
        try { const result = await connectorsApi.list(admin && all); if (current === sequence.current) { setItems(result); setSelected([]) } }
        catch (cause) { if (current === sequence.current) setError(cause) }
        finally { if (current === sequence.current) setLoading(false) }
    }, [all, admin])
    useEffect(() => { let active = true; queueMicrotask(() => { if (active) void load() }); return () => { active = false; sequence.current = Symbol() } }, [load])
    useEffect(() => { let active = true; void invokersApi.list().then(result => { if (active) setInvokers(Object.fromEntries(result.map(item => [item.key, item.name]))) }).catch(() => { if (active) setInvokers({}) }); return () => { active = false } }, [])
    const names = Object.fromEntries(items.map(item => [item.key, item.name]))
    const chosen = items.filter(item => selected.includes(item.key))
    const confirmDelete = (rows: ConnectorItem[]) => { setDeleting(rows); setDeleteError(undefined) }
    const remove = async () => {
        if (!deleting) return
        setBusy(true); setDeleteError(undefined)
        try {
            if (deleting.length === 1) await connectorsApi.remove(deleting[0].key)
            else await connectorsApi.removeMany(deleting.map(item => item.key))
            setDeleting(undefined); await load()
        } catch (cause) { setDeleteError(cause) } finally { setBusy(false) }
    }
    return <>
        <Typography.Title level={3}>{t('connectors.title')}</Typography.Title>
        <Space wrap style={{ marginBottom: 16 }}>
            <Button type="primary" onClick={() => setCreating(true)}>{t('connectors.create')}</Button>
            <Button disabled={loading} onClick={() => void load()}>{t('connectors.reload')}</Button>
            <Button danger disabled={!chosen.length || chosen.length > 100 || chosen.some(item => !can(item.access, 'delete'))} onClick={() => confirmDelete(chosen)}>{t('connectors.deleteSelected')}</Button>
            {admin && <Checkbox checked={all} onChange={event => setAll(event.target.checked)}>{t('connectors.all')}</Checkbox>}
            <Input.Search aria-label={t('connectors.search')} placeholder={t('connectors.search')} value={search} onChange={event => setSearch(event.target.value)} allowClear />
        </Space>
        <Failure error={error} names={names} />
        <Table<ConnectorItem> rowKey="key" loading={loading} dataSource={items.filter(item => `${item.name} ${item.description ?? ''} ${item.owner ?? ''} ${invokers[item.invoker] ?? item.invoker}`.toLowerCase().includes(search.toLowerCase()))} scroll={{ x: 900 }} rowSelection={{ selectedRowKeys: selected, onChange: setSelected, preserveSelectedRowKeys: true, getCheckboxProps: item => ({ disabled: !can(item.access, 'delete') }) }} columns={[
            { title: t('connectors.name'), render: (_, item) => <Link to={`/connectors/${encodeURIComponent(item.key)}`}>{item.name}</Link> },
            { title: t('connectors.description'), dataIndex: 'description' },
            { title: t('connectors.invoker'), render: (_, item) => invokers[item.invoker] ? <Link to={`/invokers/${encodeURIComponent(item.invoker)}`}>{invokers[item.invoker]}</Link> : <Typography.Text code>{item.invoker}</Typography.Text> },
            { title: t('connectors.owner'), dataIndex: 'owner' },
            { title: t('connectors.access'), render: (_, item) => t(`connectors.levels.${item.access}`) },
            { title: t('connectors.test'), render: (_, item) => <TestStatus value={item.test} /> },
            { title: t('connectors.actions'), render: (_, item) => <Space wrap>
                <Button onClick={() => navigate(`/connectors/${encodeURIComponent(item.key)}`)}>{t(can(item.access, 'edit') ? 'connectors.edit' : 'connectors.read')}</Button>
                {can(item.access, 'admin') && <Button onClick={() => setAccess(item.key)}>{t('connectors.access')}</Button>}
                {can(item.access, 'delete') && <Button danger onClick={() => confirmDelete([item])}>{t('connectors.delete')}</Button>}
            </Space> },
        ]} />
        {creating && <CreateConnectorDialog onClose={() => setCreating(false)} onCreated={key => navigate(`/connectors/${encodeURIComponent(key)}`)} onUncertain={() => void load()} />}
        {access && <ConnectorAccessDialog connectorKey={access} onClose={() => { setAccess(undefined); void load() }} />}
        <Modal open={!!deleting} title={t('connectors.confirmDelete')} onCancel={() => { if (!busy) setDeleting(undefined) }} footer={<Space><Button disabled={busy} onClick={() => setDeleting(undefined)}>{t('connectors.cancel')}</Button><Button danger loading={busy} onClick={() => void remove()}>{t('connectors.delete')}</Button></Space>}>
            <ul>{deleting?.map(item => <li key={item.key}>{item.name}</li>)}</ul><Failure error={deleteError} names={names} />
        </Modal>
    </>
}
