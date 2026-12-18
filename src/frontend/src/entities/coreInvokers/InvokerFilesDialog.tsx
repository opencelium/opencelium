import { useState } from 'react'
import { Alert, Button, Card, Checkbox, Modal, Space, Typography } from 'antd'
import { useTranslation } from 'react-i18next'
import { invokersApi, validateFiles } from './api'
import { Failure, Issues } from './Feedback'
import type { CheckResult, UploadItem } from './types'
export function InvokerFilesDialog({ mode, onClose, onUploaded }: { mode: 'upload' | 'check'; onClose: () => void; onUploaded: () => void }) {
    const { t } = useTranslation('auth')
    const [files, setFiles] = useState<File[]>([])
    const [replace, setReplace] = useState(false)
    const [busy, setBusy] = useState(false)
    const [error, setError] = useState<unknown>()
    const [results, setResults] = useState<UploadItem[]>()
    const [checked, setChecked] = useState<CheckResult>()
    const run = async () => {
        setBusy(true); setError(undefined); setResults(undefined); setChecked(undefined)
        try {
            if (mode === 'upload') { const result = await invokersApi.upload(files, replace); setResults(result); onUploaded() }
            else setChecked(await invokersApi.check(files[0]))
        } catch (cause) { setError(cause); if (mode === 'upload') onUploaded() } finally { setBusy(false) }
    }
    return <Modal open title={t(`invokers.${mode}`)} onCancel={() => { if (!busy) onClose() }} maskClosable={!busy} footer={<Space><Button disabled={busy} onClick={onClose}>{t('invokers.close')}</Button><Button type="primary" loading={busy} disabled={!files.length} onClick={() => void run()}>{t(`invokers.${mode}`)}</Button></Space>} width={760}>
        <Space orientation="vertical" style={{ width: '100%' }}>
            <Typography.Paragraph>{t(mode === 'upload' ? 'invokers.uploadHelp' : 'invokers.checkHelp')}</Typography.Paragraph>
            <input aria-label={t(`invokers.${mode}Files`)} type="file" accept={mode === 'upload' ? '.xml,.zip' : '.xml'} multiple={mode === 'upload'} disabled={busy} onChange={event => {
                const selected = Array.from(event.target.files ?? [])
                setResults(undefined); setChecked(undefined); setError(undefined)
                try { validateFiles(selected, mode === 'check'); setFiles(selected) } catch (cause) { setFiles([]); setError(cause) }
            }} />
            {mode === 'upload' && <Checkbox checked={replace} disabled={busy} onChange={event => setReplace(event.target.checked)}>{t('invokers.replaceExisting')}</Checkbox>}
            <Failure error={error} />
            {results?.map((item, index) => <Card key={index} size="small" title={item.file}>
                <Alert type={item.result === 'invalid' ? 'error' : 'success'} title={t(`invokers.results.${item.result}`)} />
                {item.name && <Typography.Paragraph>{t('invokers.savedAs', { name: item.name })}</Typography.Paragraph>}
                {item.converted && <Typography.Text>{t('invokers.converted')}</Typography.Text>}
                <Issues items={item.errors} /><Issues items={item.warnings} />
            </Card>)}
            {checked && <><Alert type={checked.valid ? 'success' : 'error'} title={t(checked.valid ? 'invokers.valid' : 'invokers.invalid')} />{checked.converted && <Typography.Text>{t('invokers.converted')}</Typography.Text>}<Issues items={checked.errors} /><Issues items={checked.warnings} /></>}
        </Space>
    </Modal>
}
