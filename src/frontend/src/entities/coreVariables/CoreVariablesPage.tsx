import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Input, Modal, Space, Table, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { useAuth } from '@features/auth/useAuth'
import { can } from '@entities/coreConnectors/types'
import { ResourceAccessDialog } from '@entities/coreConnectors/ConnectorAccessDialog'
import { variablesApi as api, type Variable } from './api'
import { display } from './form'
import { VariableDialog } from './VariableDialog'
import { Failure } from './Failure'

export default function CoreVariablesPage() {
    const { t } = useTranslation('auth')
    const { normalizedUser } = useAuth()
    const [rows, setRows] = useState<Variable[]>([])
    const [search, setSearch] = useState('')
    const [loading, setLoading] = useState(true)
    const [error, setError] = useState<unknown>()
    const [editor, setEditor] = useState<{ itemKey?: string }>()
    const [access, setAccess] = useState<string>()
    const [deleting, setDeleting] = useState<Variable>()
    const [busy, setBusy] = useState(false)
    const [deleteError, setDeleteError] = useState<unknown>()
    const sequence = useRef(0)
    const load = useCallback(async () => {
        const current = ++sequence.current
        setLoading(true)
        setError(undefined)
        try {
            const result = await api.list()
            if (current === sequence.current) setRows(result)
        } catch (e) {
            if (current === sequence.current) {
                setError(e)
                setRows([])
            }
        } finally {
            if (current === sequence.current) setLoading(false)
        }
    }, [])
    useEffect(() => {
        let active = true
        queueMicrotask(() => { if (active) void load() })
        return () => {
            active = false
        }
    }, [load])
    const remove = async () => {
        if (!deleting) return
        setBusy(true)
        try {
            await api.remove(deleting.key)
            setDeleting(undefined)
            void load()
        } catch (e) {
            setDeleteError(e)
        } finally {
            setBusy(false)
        }
    }
    return (
        <>
            <Typography.Title level={3}>{t('variables.title')}</Typography.Title>
            <Space wrap style={{ marginBottom: 16 }}>
                {normalizedUser?.roles.some((role) => role === 'ADMIN' || role === 'MEMBER') && (
                    <Button type="primary" onClick={() => setEditor({})}>
                        {t('variables.create')}
                    </Button>
                )}
                <Button disabled={loading} onClick={load}>
                    {t('connectors.reload')}
                </Button>
                <Input.Search
                    allowClear
                    placeholder={t('variables.search')}
                    aria-label={t('variables.search')}
                    onChange={(e) => setSearch(e.target.value)}
                />
            </Space>
            <Failure error={error} />
            <Table<Variable>
                rowKey="key"
                loading={loading}
                scroll={{ x: 950 }}
                dataSource={rows.filter((row) =>
                    [row.name, row.description, row.owner].some((s) => s?.toLowerCase().includes(search.toLowerCase())),
                )}
                columns={[
                    { title: t('connectors.name'), dataIndex: 'name', ellipsis: true },
                    { title: t('variables.value'), ellipsis: true, render: (_, row) => display(row) },
                    { title: t('connectors.description'), dataIndex: 'description', ellipsis: true },
                    { title: t('connectors.owner'), dataIndex: 'owner', ellipsis: true },
                    { title: t('connectors.access'), render: (_, row) => t(`connectors.levels.${row.access}`) },
                    {
                        title: t('connectors.actions'),
                        width: 320,
                        render: (_, row) => (
                            <Space wrap>
                                <Button onClick={() => setEditor({ itemKey: row.key })}>
                                    {t(can(row.access, 'edit') ? 'connectors.edit' : 'connectors.read')}
                                </Button>
                                {can(row.access, 'admin') && (
                                    <Button onClick={() => setAccess(row.key)}>{t('variables.share')}</Button>
                                )}
                                {can(row.access, 'delete') && (
                                    <Button
                                        danger
                                        onClick={() => {
                                            setDeleteError(undefined)
                                            setDeleting(row)
                                        }}
                                    >
                                        {t('connectors.delete')}
                                    </Button>
                                )}
                            </Space>
                        ),
                    },
                ]}
            />
            {editor && <VariableDialog {...editor} close={() => setEditor(undefined)} refresh={load} />}
            {access && (
                <ResourceAccessDialog
                    resourceKey={access}
                    api={api}
                    onClose={() => {
                        setAccess(undefined)
                        void load()
                    }}
                />
            )}
            {deleting && (
                <Modal
                    open
                    title={t('variables.confirm', { name: deleting.name })}
                    okText={t('connectors.delete')}
                    cancelText={t('connectors.cancel')}
                    okButtonProps={{ danger: true }}
                    confirmLoading={busy}
                    onOk={remove}
                    onCancel={() => {
                        if (!busy) setDeleting(undefined)
                    }}
                >
                    <Failure error={deleteError} />
                </Modal>
            )}
        </>
    )
}
