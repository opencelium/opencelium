import React, { useState } from 'react'
import { message } from 'antd'
import { IconButton } from '@shared/ui/primitives/IconButton'
import { Tooltip } from '@shared/ui/primitives/Tooltip'
import { NewFeature } from '@shared/ui/feedback/NewFeature/NewFeature'
import { notifyError } from '@shared/ui/feedback/notifyError'
import { useI18n } from '@shared/i18n/hooks/useI18n'
import { fetchInvokerXml } from '@entities/invoker/lib/editInvokerXml'
import { saveInvokerXml } from '@entities/invoker/lib/uploadInvoker'
import { InvokerXmlEditorDialog } from '@entities/invoker/components/InvokerXmlEditorDialog'
import { InvokerXmlUnlockDialog } from '@entities/invoker/components/InvokerXmlUnlockDialog'
import { checkMasterPasswordExistsRaw, useMasterPasswordStore } from '@features/master-password'
import type { CustomActionContext } from '@/engine/entity/EntityDefinition'

/** Row action: edits the invoker's stored XML file as it is, nothing rebuilt from the JSON. */
export const InvokerXmlEditAction: React.FC<CustomActionContext> = ({
    rowId, iconSize, tooltipPlacement, testId, isFirstRow,
}) => {
    const { t } = useI18n('entities')
    const [isLoading, setIsLoading] = useState(false)
    const [isSaving, setIsSaving] = useState(false)
    const [xml, setXml] = useState<string | null>(null)
    const [unlock, setUnlock] = useState<'password' | 'notConfigured' | null>(null)

    const load = async () => {
        setIsLoading(true)
        try {
            setXml(await fetchInvokerXml(rowId))
        } catch (err) {
            console.error(err)
            notifyError(t('invoker.list.editXml.loadError'))
        } finally {
            setIsLoading(false)
        }
    }

    const open = async () => {
        if (!useMasterPasswordStore.getState().masterPassword) {
            setIsLoading(true)
            const isConfigured = await checkMasterPasswordExistsRaw()
            setIsLoading(false)
            // The XML holds the invoker's credentials: without a master password it stays closed.
            setUnlock(isConfigured ? 'password' : 'notConfigured')
            return
        }
        await load()
    }

    const save = async (next: string) => {
        setIsSaving(true)
        try {
            await saveInvokerXml(rowId, next)
            setXml(null)
            message.success(t('invoker.list.editXml.success', { name: rowId }))
        } catch (err) {
            console.error(err)
            notifyError(t('invoker.list.editXml.error', { reason: err instanceof Error ? err.message : '' }))
        } finally {
            setIsSaving(false)
        }
    }

    const tooltip = t('invoker.list.editXml.tooltip')
    const button = (
        <IconButton
            iconProps={{ name: 'xml', color: 'primary', size: iconSize }}
            type="text"
            size="xs"
            loading={isLoading}
            onClick={open}
            testId={testId}
        />
    )

    return (
        <>
            {isFirstRow
                ? <NewFeature id="invoker-xml-edit" tooltip={tooltip} placement={tooltipPlacement}>{button}</NewFeature>
                : <Tooltip content={tooltip} placement={tooltipPlacement}>{button}</Tooltip>}
            {unlock && <InvokerXmlUnlockDialog name={rowId} isConfigured={unlock === 'password'}
                onClose={() => setUnlock(null)} onUnlock={() => { setUnlock(null); void load() }} />}
            {xml !== null && <InvokerXmlEditorDialog name={rowId} xml={xml} isSaving={isSaving}
                onClose={() => setXml(null)} onSave={(next) => void save(next)} />}
        </>
    )
}
