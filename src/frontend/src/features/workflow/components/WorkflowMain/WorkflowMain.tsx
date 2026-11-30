import { Background } from '@xyflow/react';
import { Loading } from '@shared/ui/primitives/Loading/Loading';
import { Splitter } from '@shared/ui/primitives/Splitter';
import { useEffect, useRef, useState } from 'react';
import { WorkflowCanvas } from '../WorkflowCanvas/WorkflowCanvas';
import { WorkflowLogs } from '../WorkflowLogs/WorkflowLogs';
import type { WorkflowMainProps } from './WorkflowMain.types';
import type { WorkflowLogsPanelState } from '../WorkflowLogs/WorkflowLogs.types';
import { useTestRun } from '../../test-run/useTestRun';
import { useTestRunModePromptStore } from '../../test-run/testRunModePromptStore';
import { useMethodLabels } from '../WorkflowLogs/useMethodLabels';
import { WorkflowViewHost } from '../../views/WorkflowViewHost';
import { EditorWindowHost } from '../../editor-window/EditorWindowHost';

export const WorkflowMain = ({ loading, canvas, views }: WorkflowMainProps) => {
	const testRun = useTestRun();
	const [logsPanel, setLogsPanel] = useState<WorkflowLogsPanelState>('minimized');
	const [logsPaneHeight, setLogsPaneHeight] = useState(430);
	const wasActiveRef = useRef(false);
	const isActive = (testRun?.phase ?? 'idle') !== 'idle' || !!testRun?.revealPending;
	useEffect(() => {
		if (isActive !== wasActiveRef.current) {
			setLogsPanel((current) => current === 'minimized' ? 'normal' : current);
		}
		wasActiveRef.current = isActive;
	}, [isActive]);

	// The mode dialog shown before a run points at the logs header's Live toggle,
	// which only exists while the panel is open — so the dialog forces the panel
	// open for as long as it is up (the run it is about to start would open it a
	// moment later anyway, via the isActive effect above). Derived rather than
	// pushed into logsPanel so dismissing the dialog without starting anything
	// puts the panel back on its own.
	const isModePromptOpen = useTestRunModePromptStore((state) => state.isOpen);
	const panel = logsPanel === 'minimized' && isModePromptOpen ? 'normal' : logsPanel;

	// The log panel names methods the way the canvas does, so a renamed step reads
	// the same in both places.
	const resolveMethodLabel = useMethodLabels(canvas.nodes, canvas.edges);

	// Only the panel state knows whether the logs card is a pane below the canvas
	// or the bar floating over its bottom edge, and the canvas' own bottom-right
	// content has to sit above it — hence a prop rather than something the canvas
	// could work out for itself.
	const canvasElement = <div className='workflowViewStage'>
		<WorkflowCanvas {...canvas} hasOverlaidLogsBar={panel !== 'normal'}>
			<Background gap={16} size={1} />
		</WorkflowCanvas>
		<WorkflowViewHost nodes={canvas.nodes} edges={canvas.edges} fieldBindings={canvas.fieldBindings}
			onNodesChange={canvas.onNodesChange} onNodeDoubleClick={canvas.onNodeDoubleClick}
			onOpenContextMenu={canvas.onOpenContextMenu} hasOverlaidLogsBar={panel !== 'normal'} {...views} />
		<EditorWindowHost hasOverlaidLogsBar={panel !== 'normal'} />
	</div>;
	const logsElement = <WorkflowLogs panel={panel} onPanelChange={setLogsPanel}
		resolveMethodLabel={resolveMethodLabel} />;

	return <div className='workflowMain'>
		{loading ? <div style={{ width: '100%', height: '100%', display: 'flex',
			alignItems: 'center', justifyContent: 'center' }}>
			<Loading size='lg' />
		</div> : <>
			<Splitter layout='vertical' className='workflowSplitter'
				panels={panel === 'normal' ? [
					{ key: 'canvas', content: canvasElement, min: 160 },
					{ key: 'logs', content: logsElement, defaultSize: logsPaneHeight,
						min: 120, max: '80%' },
				] : [{ key: 'canvas', content: canvasElement, min: 160 }]}
				onResizeEnd={(sizes) => setLogsPaneHeight(sizes[1] ?? logsPaneHeight)} />
			{panel !== 'normal' && logsElement}
		</>}
	</div>;
};
