import React from 'react'
import { Dialog } from '@shared/ui/primitives/Dialog'
import { MasterPasswordDialog } from '@features/master-password'
import { useI18n } from '@shared/i18n/hooks/useI18n'

type Props = {
    name: string
    onClose: () => void
    onUnlock: () => void
}

/** Asks for the master password before the invoker's XML is opened for editing. */
export const InvokerXmlUnlockDialog: React.FC<Props> = ({ name, onClose, onUnlock }) => {
    const { t } = useI18n('entities')

    return (
        <Dialog open onClose={onClose} title={t('invoker.list.editXml.title', { name })} footer={null} width={520}>
            <MasterPasswordDialog bare onUnlock={onUnlock} />
        </Dialog>
    )
}
