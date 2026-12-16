import React from 'react'
import { Hint } from '@shared/ui/primitives/Hint'
import { useI18n } from '@shared/i18n/hooks/useI18n'
import { MasterPasswordDialog } from '@features/master-password/ui/MasterPasswordDialog'

/** Width of the dialogs that host this content, so every entry point matches. */
export const MASTER_PASSWORD_DIALOG_WIDTH = 520

type Props = {
    /** False when no master password is configured: only explains how to set one. */
    isConfigured: boolean
    onUnlock: () => void
}

/**
 * Body of the small dialog shown before an item opens for editing: the master
 * password prompt, or a hint when none is configured. Shared by every edit
 * entry point that requires the master password so they all look the same.
 */
export const MasterPasswordUnlockContent: React.FC<Props> = ({ isConfigured, onUnlock }) => {
    const { t } = useI18n('common')

    return isConfigured
        ? <MasterPasswordDialog bare onUnlock={onUnlock} />
        : <Hint noPrefix type="warning">{t('masterPasswordGate.notConfigured')}</Hint>
}
