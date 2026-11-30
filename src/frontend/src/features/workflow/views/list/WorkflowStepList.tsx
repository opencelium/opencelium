import { useMemo, useState, type MouseEvent as ReactMouseEvent } from 'react';
import { getCoreRowModel, getSortedRowModel, useReactTable, type SortingState } from '@tanstack/react-table';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Table } from '@shared/ui/primitives/Table';
import type { WorkflowContextMenu, WorkflowEdgeModel, WorkflowNodeModel } from '../../types/workflow.types';
import { useViewBindings } from '../model/useViewBindings';
import { useViewSystems } from '../model/useViewSystems';
import { buildViewSteps } from '../model/viewSteps';
import type { ViewEditorTarget } from '../model/viewEditorTargets';
import { getStepListColumns, stepNameOf, type StepListRow } from './getStepListColumns';
import { filterStepRows, type StepListFilter } from './stepListFilter';
import { buildStepListKeyHandler } from './stepListKeyboard';
import { StepListToolbar } from './StepListToolbar';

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
	const [filter, setFilter] = useState<StepListFilter>({ query: '', isLinkedOnly: false });
	const [sorting, setSorting] = useState<SortingState>([]);
	const allRows = useMemo<StepListRow[]>(() => buildViewSteps(nodes, edges).map((step) => ({
		step, system: systemOf(step.id), summary: summaryByNodeId.get(step.id) ?? null,
	})), [edges, nodes, summaryByNodeId, systemOf]);
	const rows = useMemo(() => filterStepRows(allRows, filter, (row) => stepNameOf(row.step, t)),
		[allRows, filter, t]);
	const columns = useMemo(() => getStepListColumns({ t, isEditLocked, onOpenEditor }),
		[isEditLocked, onOpenEditor, t]);
	const tableInstance = useReactTable({
		data: rows,
		columns,
		state: { sorting },
		onSortingChange: setSorting,
		enableRowSelection: false,
		getRowId: (row) => row.step.id,
		getCoreRowModel: getCoreRowModel(),
		getSortedRowModel: getSortedRowModel(),
	});
	const handleKeyDown = buildStepListKeyHandler({
		steps: tableInstance.getRowModel().rows.map((row) => row.original.step),
		isEditLocked, onSelectNode, onOpenEditor, onOpenContextMenu,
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

	return <div className='workflowViewList' data-testid='workflow-view-list' tabIndex={0}
		aria-label={t('views.modes.list')} onKeyDown={handleKeyDown}
		onDoubleClick={handleDoubleClick} onContextMenu={handleContextMenu}>
		<StepListToolbar filter={filter} shownCount={rows.length} totalCount={allRows.length} onChange={setFilter} />
		<Table<StepListRow>
			data={rows}
			columns={columns}
			tableInstance={tableInstance}
			emptyState={<span>{t(allRows.length ? 'views.list.noMatch' : 'views.list.empty')}</span>}
			onRowClick={(row) => onSelectNode(row.step.id)}
			rowClassName={(row) => row.step.node.selected ? 'workflowViewListRowSelected' : undefined}
		/>
	</div>;
}
