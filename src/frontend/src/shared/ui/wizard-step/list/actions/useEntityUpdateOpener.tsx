import React, {useCallback} from 'react';
import {useLocation, useNavigate} from 'react-router-dom';
import {useDialog} from '@shared/ui/dialog/useDialog';
import {EntityDialogContent} from '@/engine/entity/runtime/genererics/EntityDialogContent';
import type {EntityDefinition, UpdateActionConfig} from '@/engine/entity/EntityDefinition';
import {resolveActionValue} from './resolveAction';
import {buildTestId} from '@shared/testing/testId';
import {useI18n} from '@shared/i18n/hooks/useI18n';
import {
    MASTER_PASSWORD_DIALOG_WIDTH,
    MasterPasswordUnlockContent,
    checkMasterPasswordExistsRaw,
    useMasterPasswordStore,
} from '@features/master-password';

/**
 * Open the entity update flow for a row — a custom navigation URL when the
 * action defines one, otherwise the update dialog (with the action's own content, if any). Shared by the row-action
 * button and the clickable-row handler so both behave identically.
 *
 * Entities whose update mode `requiresMasterPassword` first get a small dialog:
 * the master password prompt, or a hint when none is configured (the wizard then
 * never opens). The same dialog as the invoker's Edit as XML action.
 */
export function useEntityUpdateOpener() {
    const dialog = useDialog();
    const navigate = useNavigate();
    const { pathname, search } = useLocation();
    const { t } = useI18n('entities');
    const { t: tCommon } = useI18n('common');

    return useCallback(
        (entity: EntityDefinition, config: UpdateActionConfig, row: unknown, rowId: string) => {
            const value = resolveActionValue(row, config.field, rowId);

            if (config.buildNavigationUrl) {
                const url = config.buildNavigationUrl(entity, value, row);
                const state = pathname === '/workflow' && url.startsWith('/workflow/update/')
                    ? { workflowListSearch: search }
                    : undefined;
                navigate(url, { state });
                return;
            }

            const openWizard = () => {
                const id = dialog.open({
                    width: 1000,
                    top: 18,
                    testId: buildTestId(entity.name, 'update-dialog'),
                    content: config.renderDialogContent?.({ value, row, close: () => dialog.closeById(id) }) ?? (
                        <EntityDialogContent
                            entityName={entity.name}
                            mode="update"
                            identifier={value}
                            onSuccess={() => dialog.closeById(id)}
                        />
                    ),
                });
            };

            const updateMode = entity.wizard.modes?.update;
            if (!updateMode?.requiresMasterPassword || useMasterPasswordStore.getState().masterPassword) {
                openWizard();
                return;
            }

            void checkMasterPasswordExistsRaw().then((isConfigured) => {
                const header = updateMode.header ? t(updateMode.header) : entity.name;
                const unlockId = dialog.open({
                    width: MASTER_PASSWORD_DIALOG_WIDTH,
                    title: tCommon('masterPasswordGate.dialogTitle', { header, name: value }),
                    footer: null,
                    testId: buildTestId(entity.name, 'unlock-dialog'),
                    content: (
                        <MasterPasswordUnlockContent
                            isConfigured={isConfigured}
                            onUnlock={() => {
                                dialog.closeById(unlockId);
                                openWizard();
                            }}
                        />
                    ),
                });
            });
        },
        [dialog, navigate, pathname, search, t, tCommon],
    );
}
