import { useRef, type CSSProperties } from 'react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { selectWindowStyle, useWorkflowViewStore } from '../views/workflowViewStore';
import { useEditorWindowHostStore } from './editorWindowHostStore';
import { usePopoverPlacement } from './usePopoverPlacement';
import { useResizeHandle } from './useResizeHandle';

type Props = {
	/** The minimized logs bar floats over the canvas' bottom edge; docked panels end above it. */
	hasOverlaidLogsBar: boolean;
};

/**
 * The surface docked editors render into, laid over the canvas (and any view on
 * it). Empty, it takes no room and catches no clicks — see editor-window.css.
 */
export function EditorWindowHost({ hasOverlaidLogsBar }: Props) {
	const { t } = useI18n('workflow');
	const windowStyle = useWorkflowViewStore(selectWindowStyle);
	const setMainSlot = useEditorWindowHostStore((state) => state.setMainSlot);
	const setAsideSlot = useEditorWindowHostStore((state) => state.setAsideSlot);
	const anchorNodeId = useEditorWindowHostStore((state) => state.anchorNodeId);
	const hostRef = useRef<HTMLDivElement | null>(null);
	const inspector = useResizeHandle({ axis: 'x', initial: 470, min: 380, maxRatio: 0.8 });
	const drawer = useResizeHandle({ axis: 'y', initial: 340, min: 200, maxRatio: 0.85 });
	const placement = usePopoverPlacement(hostRef, anchorNodeId, windowStyle === 'popover');

	if (windowStyle === 'modal') return null;

	const style: CSSProperties | undefined = windowStyle === 'inspector' ? { width: inspector.size }
		: windowStyle === 'drawer' ? { height: drawer.size }
		: windowStyle === 'popover' ? placement ? { left: placement.left, top: placement.top } : { visibility: 'hidden' }
		: undefined;
	const resize = windowStyle === 'inspector' ? inspector : windowStyle === 'drawer' ? drawer : null;
	const className = ['editorWindowHost', `editorWindowHost--${windowStyle}`,
		hasOverlaidLogsBar ? 'editorWindowHost--aboveLogs' : '',
		placement ? `editorWindowHost--popover-${placement.side}` : ''].filter(Boolean).join(' ');

	return <div ref={hostRef} className={className} style={style} data-testid={`workflow-editor-window-${windowStyle}`}>
		{resize && <div className='editorWindowResize' role='separator' aria-label={t('editorWindow.resize')}
			onPointerDown={resize.onPointerDown} />}
		<div ref={setMainSlot} className='editorWindowSlot' />
		<div ref={setAsideSlot} className='editorWindowSlot editorWindowSlot--aside' />
	</div>;
}
