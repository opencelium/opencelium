import { useEffect, useState } from 'react'
import { Button, Form, Input, Modal, Select, Space, Table, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { connectorsApi } from './api'
import { Failure } from './Feedback'
import { problem } from './helpers'
import type { AccessChange, AccessEntry, AccessLevel, AccessView } from './types'
export function ConnectorAccessDialog({ connectorKey, onClose }: { connectorKey: string; onClose: () => void }) {
    return <ResourceAccessDialog resourceKey={connectorKey} api={connectorsApi} onClose={onClose} />
}

type AccessApi = Pick<typeof connectorsApi, 'access' | 'share'>
export function ResourceAccessDialog({ resourceKey, api, onClose }: { resourceKey: string; api: AccessApi; onClose: () => void }) {
    const { t } = useTranslation('auth')
    const [value, setValue] = useState<AccessView>()
    const [error, setError] = useState<unknown>()
    const [busy, setBusy] = useState(false)
    const [subject, setSubject] = useState<'user' | 'everyone'>('user')
    const [username, setUsername] = useState('')
    const [level, setLevel] = useState<AccessLevel | 'none'>('view')
    useEffect(() => {
        let active = true
        void api.access(resourceKey).then(result => { if (active) setValue(result) }).catch(cause => { if (active) setError(cause) })
        return () => { active = false }
    }, [api, resourceKey])
    const change = async (body: AccessChange) => {
        setBusy(true); setError(undefined)
        try { setValue(await api.share(resourceKey, body)) } catch (cause) { setError(cause) } finally { setBusy(false) }
    }
    const subjectError = ['unknown-user', 'ambiguous-user', 'owner-access-entry'].includes(problem(error).code) ? t(`connectors.errors.${problem(error).code}`) : undefined
    const levels = (everyone: boolean) => ['view', 'execute', 'edit', 'delete', ...(everyone ? [] : ['admin']), 'none'].map(item => ({ value: item, label: t(`connectors.levels.${item}`) }))
    return <Modal open title={t('connectors.access')} onCancel={onClose} footer={<Button onClick={onClose}>{t('connectors.close')}</Button>} width={720}>
        <Typography.Paragraph>{t('connectors.owner')}: {value?.owner ?? '—'}</Typography.Paragraph>
        <Table<AccessEntry> loading={!value && !error} dataSource={value?.entries} rowKey={entry => entry.everyone ? 'everyone' : `user:${entry.user}`} pagination={false} columns={[
            { title: t('connectors.subject'), render: (_, entry) => entry.everyone ? t('connectors.everyone') : entry.user },
            { title: t('connectors.access'), render: (_, entry) => <Select aria-label={`${t('connectors.access')} ${entry.user ?? t('connectors.everyone')}`} disabled={busy || entry.user === value?.owner} value={entry.level} options={levels(entry.everyone === true)} onChange={next => void change(entry.everyone ? { everyone: true, level: next as Exclude<AccessLevel, 'admin'> | 'none' } : { user: entry.user!, level: next })} /> },
        ]} />
        <Form layout="vertical" onFinish={() => void change(subject === 'everyone' ? { everyone: true, level: level as Exclude<AccessLevel, 'admin'> | 'none' } : { user: username.trim(), level })}>
            <Form.Item label={t('connectors.subject')}><Select value={subject} disabled={busy} options={[{ value: 'user', label: t('connectors.user') }, { value: 'everyone', label: t('connectors.everyone') }]} onChange={next => { setSubject(next); if (next === 'everyone' && level === 'admin') setLevel('view') }} /></Form.Item>
            {subject === 'user' && <Form.Item label={t('connectors.username')} validateStatus={subjectError ? 'error' : undefined} help={subjectError}><Input value={username} disabled={busy} onChange={event => setUsername(event.target.value)} /></Form.Item>}
            <Space wrap><Select aria-label={t('connectors.newLevel')} value={level} options={levels(subject === 'everyone')} disabled={busy} onChange={setLevel} /><Button htmlType="submit" type="primary" loading={busy} disabled={!value || (subject === 'user' && (!username.trim() || username.trim() === value.owner))}>{t('connectors.apply')}</Button></Space>
            <div role="status" style={{ marginTop: 16 }}><Failure error={subjectError && subject === 'user' ? undefined : error} /></div>
        </Form>
    </Modal>
}
