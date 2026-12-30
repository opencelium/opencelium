import { ArrowLeft } from 'lucide-react';
import { useCoreWorkflow } from '@entities/coreWorkflows/context';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { HeaderSaveDialog } from '../header/HeaderSaveDialog/HeaderSaveDialog';
import { headerMenuItems } from '../header/HeaderMenu/headerMenuItems';
import { WorkflowHeaderActions } from './WorkflowHeaderActions';
import { WorkflowHeaderInfo } from './WorkflowHeaderInfo';
import type { WorkflowHeaderProps } from './WorkflowHeader.types';
import { useWorkflowHeaderState } from './useWorkflowHeaderState';

export function WorkflowHeader({
	onOpenHistory, onSave, confirmBeforeSave, onMenuItemSelect, menuLoadingItemId,
	saveDisabled = false, readOnly = false, testRunLocked = false, loading = false, schedulesSlot, problemsSlot, onToggleSchedules, hasSavedConnection = false, ...stateProps
}: WorkflowHeaderProps) {
	const { t } = useI18n('workflow');
	const core = !!useCoreWorkflow();
	const state = useWorkflowHeaderState({
		...stateProps,
		onNameCommitted: core ? undefined : (title, description) =>
			onSave({ title, description, comment: t('saveDialog.autoNameChangeComment', { name: title }) }),
		onDescriptionCommitted: core ? undefined : (title, description) =>
			onSave({ title, description, comment: t('saveDialog.autoDescriptionChangeComment', { description }) }),
	});
	const [saveDialogOpen, setSaveDialogOpen] = useState(false);
	const [saveComment, setSaveComment] = useState('');
	const menuItems = useMemo(
		// The change history walks the in-session undo stack, so it only exists
		// where editing does.
		() => (core ? [
            ...(!readOnly && hasSavedConnection ? [{id:'full',labelKey:'auth:wf.full'}] : []),
            ...headerMenuItems.filter(item => ['change-history','shortcuts','exit'].includes(item.id)),
        ] : headerMenuItems)
			.filter((item) => !(readOnly && item.id === 'change-history'))
			.map((item) => {
				if (testRunLocked && (item.id === 'assign-category' || item.id === 'version-history'
					|| item.id === 'load-template' || item.id === 'edit-json')) {
					return {
						...item,
						disabled: true,
						disabledTooltipKey: 'headerMenu.testRunLockedHint',
					};
				}
				if (item.id === 'download-template') {
					return {
						...item,
						disabled: !hasSavedConnection,
						disabledTooltipKey: 'headerMenu.downloadAsTemplateDisabledHint',
					};
				}
				if (item.id === 'assign-category') {
					return {
						...item,
						disabled: !hasSavedConnection,
						disabledTooltipKey: 'headerMenu.assignCategoryDisabledHint',
					};
				}
				return item;
			}),
		[core, hasSavedConnection, readOnly, testRunLocked],
	);

	// Ctrl+S while the problems confirm is up would otherwise stack a second one.
	const isCheckingSaveRef = useRef(false);
	const openSaveDialog = async () => {
		if (isCheckingSaveRef.current) return;
		isCheckingSaveRef.current = true;
		try {
			if (!(await state.prepareSave(t('messages.enterWorkflowName')))) return;
			if (core) {
				await onSave({
					title: state.editing === 'name' ? state.draftName.trim() : state.name,
					description: state.editing === 'description' ? state.draftDescription.trim() : state.description,
					comment: '',
				});
				return;
			}
			if (confirmBeforeSave && !(await confirmBeforeSave())) return;
			setSaveDialogOpen(true);
		} finally {
			isCheckingSaveRef.current = false;
		}
	};
	const closeSaveDialog = () => {
		setSaveDialogOpen(false);
		setSaveComment('');
	};

	const openSaveDialogRef = useRef(openSaveDialog);
	openSaveDialogRef.current = openSaveDialog;

	useEffect(() => {
		const handleSaveShortcut = (event: KeyboardEvent) => {
			if (!(event.ctrlKey || event.metaKey) || event.key.toLowerCase() !== 's') return;
			event.preventDefault();
			if (readOnly || saveDisabled || saveDialogOpen) return;
			void openSaveDialogRef.current();
		};
		window.addEventListener('keydown', handleSaveShortcut);
		return () => window.removeEventListener('keydown', handleSaveShortcut);
	}, [readOnly, saveDisabled, saveDialogOpen]);

	return (
		<>
			<div className={`headerCard ${state.nameError ? 'headerCardWithInlineError' : ''}`}>
				<div className='headerInlineInfo'>
					{core && (
						<button type="button" className="iconButton" data-testid="workflow-back"
							title={t('headerMenu.exit')} aria-label={t('headerMenu.exit')}
							onClick={() => onMenuItemSelect?.({ id: 'exit', labelKey: 'headerMenu.exit', section: 'exit' })}>
							<ArrowLeft size={16} />
						</button>
					)}
					<WorkflowHeaderInfo loading={loading} readOnly={readOnly} state={state} />
				</div>
				<WorkflowHeaderActions items={menuItems} loadingItemId={menuLoadingItemId}
					onOpenHistory={onOpenHistory} onMenuItemSelect={onMenuItemSelect}
					onSave={openSaveDialog} readOnly={readOnly} saveDisabled={saveDisabled}
					saveDialogOpen={saveDialogOpen} schedulesSlot={schedulesSlot} problemsSlot={problemsSlot} onToggleSchedules={onToggleSchedules}
				/>
			</div>
			<HeaderSaveDialog open={saveDialogOpen} value={saveComment}
				onChange={setSaveComment} onClose={closeSaveDialog} saveDisabled={saveDisabled}
				onSave={async () => {
					try {
						await onSave({ title: state.name, description: state.description, comment: saveComment });
					} catch {
						// A rejected save reports itself on the page behind this dialog —
						// a sticky notification, plus a red ring on the node the backend
						// named — so the overlay has to come down for any of it to be
						// seen. The typed comment is kept for the retry.
						setSaveDialogOpen(false);
						return;
					}
					closeSaveDialog();
				}}
			/>
		</>
	);
}
