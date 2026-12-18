import { useEffect, useState } from 'react'
import { Button, Form, Input, Modal, Select, Space, Table, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { invokersApi } from './api'
import { Failure } from './Feedback'
import type { AccessChange, AccessEntry, AccessLevel, AccessView } from './types'
export function InvokerAccessDialog({ invokerKey, onClose }: { invokerKey: string; onClose: () => void }) {
    const { t } = useTranslation('auth')
    const [value, setValue] = useState<AccessView>()
    const [error, setError] = useState<unknown>()
    const [busy, setBusy] = useState(false)
    const [subject, setSubject] = useState<'user' | 'everyone'>('user')
    const [username, setUsername] = useState('')
    const [level, setLevel] = useState<AccessLevel | 'none'>('view')
    useEffect(() => {
        let active = true
        void invokersApi.access(invokerKey).then(result => { if (active) setValue(result) }).catch(cause => { if (active) setError(cause) })
        return () => { active = false }
    }, [invokerKey])
    const change = async (body: AccessChange) => {
        setBusy(true); setError(undefined)
        try { setValue(await invokersApi.share(invokerKey, body)) } catch (cause) { setError(cause) } finally { setBusy(false) }
    }
    const levels = (everyone: boolean) => ['view', 'edit', 'delete', ...(everyone ? [] : ['admin']), 'none'].map(item => ({ value: item, label: t(`invokers.levels.${item}`) }))
    return <Modal open title={t('invokers.access')} onCancel={onClose} footer={<Button onClick={onClose}>{t('invokers.close')}</Button>} width={720}>
        <Typography.Paragraph>{t('invokers.owner')}: {value?.owner ?? '—'}</Typography.Paragraph>
        <Table<AccessEntry> loading={!value && !error} dataSource={value?.entries} rowKey={entry => entry.everyone ? 'everyone' : `user:${entry.user}`} pagination={false} columns={[
            { title: t('invokers.subject'), render: (_, entry) => entry.everyone ? t('invokers.everyone') : entry.user },
            { title: t('invokers.access'), render: (_, entry) => <Select aria-label={`${t('invokers.access')} ${entry.user ?? t('invokers.everyone')}`} disabled={busy || entry.user === value?.owner} value={entry.level} options={levels(entry.everyone === true)} onChange={next => void change(entry.everyone ? { everyone: true, level: next as Exclude<AccessLevel, 'admin'> | 'none' } : { user: entry.user!, level: next })} /> },
        ]} />
        <Form layout="vertical" onFinish={() => void change(subject === 'everyone' ? { everyone: true, level: level as Exclude<AccessLevel, 'admin'> | 'none' } : { user: username.trim(), level })}>
            <Form.Item label={t('invokers.subject')}><Select value={subject} disabled={busy} options={[{ value: 'user', label: t('invokers.user') }, { value: 'everyone', label: t('invokers.everyone') }]} onChange={next => { setSubject(next); if (next === 'everyone' && level === 'admin') setLevel('view') }} /></Form.Item>
            {subject === 'user' && <Form.Item label={t('invokers.username')}><Input value={username} disabled={busy} onChange={event => setUsername(event.target.value)} /></Form.Item>}
            <Space wrap><Select aria-label={t('invokers.newLevel')} value={level} options={levels(subject === 'everyone')} disabled={busy} onChange={setLevel} /><Button htmlType="submit" type="primary" loading={busy} disabled={!value || (subject === 'user' && (!username.trim() || username.trim() === value.owner))}>{t('invokers.apply')}</Button></Space>
            <div role="status" style={{ marginTop: 16 }}><Failure error={error} /></div>
        </Form>
    </Modal>
}
