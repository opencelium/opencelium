import React from 'react'
import { Dialog } from '@shared/ui/primitives/Dialog'
import { MASTER_PASSWORD_DIALOG_WIDTH, MasterPasswordUnlockContent } from '@features/master-password'
import { useI18n } from '@shared/i18n/hooks/useI18n'

type Props = {
    name: string
    /** False when no master password is configured: the dialog only explains how to set one. */
    isConfigured: boolean
    onClose: () => void
    onUnlock: () => void
}

/**
 * Asks for the master password before the invoker's XML is opened for editing,
 * or explains how to configure one when none is set. Looks the same as the
 * update action's prompt (see useEntityUpdateOpener).
 */
export const InvokerXmlUnlockDialog: React.FC<Props> = ({ name, isConfigured, onClose, onUnlock }) => {
    const { t } = useI18n('entities')

    return (
        <Dialog open onClose={onClose} title={t('invoker.list.editXml.title', { name })} footer={null} width={MASTER_PASSWORD_DIALOG_WIDTH}>
            <MasterPasswordUnlockContent isConfigured={isConfigured} onUnlock={onUnlock} />
        </Dialog>
    )
}
