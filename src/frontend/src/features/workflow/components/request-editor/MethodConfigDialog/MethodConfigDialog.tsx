import { Button, Modal } from 'antd';
import { Provider } from 'react-redux';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { LiveInspectHint } from '../utils/LiveInspectHint';
import { MethodConfigDialogEditor } from './MethodConfigDialogEditors';
import type { MethodConfigDialogProps } from './MethodConfigDialog.types';
import { useMethodConfigDialogState } from './useMethodConfigDialogState';
import '../../dialogHeader.css';
import { useMaximizableModal } from '../../dialog-maximize/useMaximizableModal';
import { EditorWindowFrame } from '../../../editor-window/EditorWindowFrame';
import { selectWindowStyle, useWorkflowViewStore } from '../../../views/workflowViewStore';

export function MethodConfigDialog(props: MethodConfigDialogProps) {
	const { open, node, mode } = props;
	const { t } = useI18n('workflow');
	const { store, persistCurrentConfig } = useMethodConfigDialogState(props);
	const isUrlMode = mode === 'url';
	const { modalProps, toggle: maximizeToggle, isMaximized } = useMaximizableModal({
		open: open && !!node,
		layout: isUrlMode ? { width: 1180, className: 'wfDialog' } : { width: '94vw', style: { top: 18 }, className: 'wfDialog' },
		testId: 'workflow-method-dialog-maximize',
	});
	// Maximized, the fullscreen body is a flex item filling the viewport, so the editor fills it
	// instead of keeping the fixed height sized for the floating dialog.
	const isFillingBody = !isUrlMode && isMaximized;
	const windowStyle = useWorkflowViewStore(selectWindowStyle);

	if (!open || !node) return null;
	const title = mode === 'body' ? t('methodConfig.body')
		: mode === 'header' ? t('methodConfig.header') : t('methodConfig.requestUrl');
	// Keyed by the session so switching step or tab in a docked editor starts its content fresh.
	const editor = <Provider store={store}>
		<MethodConfigDialogEditor key={`${node.id}:${mode}`} mode={mode} nodeId={node.id} />
	</Provider>;
	const closeButton = <Button key='close' type='primary' onClick={persistCurrentConfig}
		data-testid='workflow-method-dialog-close'>
		{t('actions.close')}
	</Button>;

	if (windowStyle !== 'modal') {
		return <EditorWindowFrame node={node} activeTab={mode ?? 'url'} title={title}
			testId='workflow-method-window' onClose={persistCurrentConfig} footer={closeButton}>
			<div className='editorWindowFill' data-testid={`workflow-method-dialog-${mode}`}>
				<LiveInspectHint />
				<div className='editorWindowFillMain'>{editor}</div>
			</div>
		</EditorWindowFrame>;
	}

	return (
		<Modal
			open={open}
			onCancel={persistCurrentConfig}
			{...modalProps}
			destroyOnHidden
			title={title}
			closeIcon={<span className='wfDialogClose'>×</span>}
			styles={{
				body: {
					paddingTop: 8,
					...(isFillingBody ? { display: 'flex', flexDirection: 'column', overflow: 'hidden' }
						: !isUrlMode ? { height: 'calc(100vh - 191px)', overflow: 'hidden' } : null),
				},
			}}
			footer={[closeButton]}
		>
			{maximizeToggle}
			{/* Flex column rather than the editor owning the fixed height directly:
			    the hint above it appears only while a run is paused, and the editor
			    has to give that row its space instead of overflowing the dialog. */}
			<div data-testid={`workflow-method-dialog-${mode}`}
				style={{
					display: 'flex',
					flexDirection: 'column',
					...(isFillingBody ? { flex: 1, minHeight: 0 }
						: { height: !isUrlMode ? 'calc(100vh - 199px)' : undefined }),
				}}>
				<LiveInspectHint />
				<div style={!isUrlMode ? { flex: 1, minHeight: 0 } : undefined}>
					{editor}
				</div>
			</div>
		</Modal>
	);
}
