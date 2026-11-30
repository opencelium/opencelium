import { useMemo, type MouseEvent as ReactMouseEvent } from 'react';
import { getCoreRowModel, useReactTable } from '@tanstack/react-table';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Table } from '@shared/ui/primitives/Table';
import type { WorkflowContextMenu, WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import { useViewBindings } from '../model/useViewBindings';
import { useViewSystems } from '../model/useViewSystems';
import { buildViewSteps } from '../model/viewSteps';
import type { ViewEditorTarget } from '../model/viewEditorTargets';
import { getStepListColumns, type StepListRow } from './getStepListColumns';

type Props = {
	nodes: WorkflowNodeModel[];
	edges: WorkflowEdgeModel[];
	fieldBindings?: readonly unknown[];
	isEditLocked: boolean;
	onSelectNode: (nodeId: string | null) => void;
	onOpenEditor: (nodeId: string, target: ViewEditorTarget) => void;
	onNodeDoubleClick?: (event: ReactMouseEvent, node: WorkflowNodeModel) => void;
	onOpenContextMenu?: (menu: WorkflowContextMenu | null) => void;
};

/** Each step as a table row in execution order, indented under the operator that contains it. */
export function WorkflowStepList({ nodes, edges, fieldBindings, isEditLocked, onSelectNode, onOpenEditor,
	onNodeDoubleClick, onOpenContextMenu }: Props) {
	const { t } = useI18n('workflow');
	const { systemOf } = useViewSystems(nodes, edges);
	const { summaryByNodeId } = useViewBindings(nodes, edges, fieldBindings);
	const rows = useMemo<StepListRow[]>(() => buildViewSteps(nodes, edges).map((step) => ({
		step, system: systemOf(step.id), summary: summaryByNodeId.get(step.id) ?? null,
	})), [edges, nodes, summaryByNodeId, systemOf]);
	const columns = useMemo(() => getStepListColumns({ t, isEditLocked, onOpenEditor }),
		[isEditLocked, onOpenEditor, t]);
	const tableInstance = useReactTable({
		data: rows,
		columns,
		enableRowSelection: false,
		getRowId: (row) => row.step.id,
		getCoreRowModel: getCoreRowModel(),
	});

	// The table primitive only reports plain row clicks, so double-click and the
	// context menu are read off the row's step cell instead.
	const stepOfEvent = (event: ReactMouseEvent) => {
		const id = (event.target as HTMLElement).closest('tr')
			?.querySelector<HTMLElement>('[data-step-id]')?.dataset.stepId;
		return rows.find((row) => row.step.id === id)?.step ?? null;
	};
	const handleDoubleClick = (event: ReactMouseEvent) => {
		const step = stepOfEvent(event);
		if (step && step.kind !== 'start' && !isEditLocked) onNodeDoubleClick?.(event, step.node);
	};
	const handleContextMenu = (event: ReactMouseEvent) => {
		const step = stepOfEvent(event);
		if (!step || step.kind === 'start') return;
		event.preventDefault();
		onSelectNode(step.id);
		onOpenContextMenu?.({ nodeId: step.id, x: event.clientX, y: event.clientY, kind: step.node.type });
	};

	return <div className='workflowViewList' data-testid='workflow-view-list'
		onDoubleClick={handleDoubleClick} onContextMenu={handleContextMenu}>
		<Table<StepListRow>
			data={rows}
			columns={columns}
			tableInstance={tableInstance}
			emptyState={<span>{t('views.list.empty')}</span>}
			onRowClick={(row) => onSelectNode(row.step.id)}
			rowClassName={(row) => row.step.node.selected ? 'workflowViewListRowSelected' : undefined}
		/>
	</div>;
}
