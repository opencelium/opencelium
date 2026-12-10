import React from 'react'
import { Dialog } from '@shared/ui/primitives/Dialog'
import { MasterPasswordDialog } from '@features/master-password'
import { useI18n } from '@shared/i18n/hooks/useI18n'
import { Hint } from '@shared/ui/primitives/Hint'

type Props = {
    name: string
    /** False when no master password is configured: the dialog only explains how to set one. */
    isConfigured: boolean
    onClose: () => void
    onUnlock: () => void
}

/**
 * Asks for the master password before the invoker's XML is opened for editing,
 * or explains how to configure one when none is set.
 */
export const InvokerXmlUnlockDialog: React.FC<Props> = ({ name, isConfigured, onClose, onUnlock }) => {
    const { t } = useI18n('entities')
    const { t: tCommon } = useI18n('common')

    return (
        <Dialog open onClose={onClose} title={t('invoker.list.editXml.title', { name })} footer={null} width={520}>
            {isConfigured
                ? <MasterPasswordDialog bare onUnlock={onUnlock} />
                : <Hint noPrefix type="warning">{tCommon('masterPasswordGate.notConfigured')}</Hint>}
        </Dialog>
    )
}
