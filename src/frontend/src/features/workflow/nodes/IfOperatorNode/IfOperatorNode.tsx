import { useEffect } from 'react';
import { Plus } from 'lucide-react';
import { useCoreWorkflow } from '@entities/coreWorkflows/context';
import type { NodeProps } from '@xyflow/react';
import { Handle, Position, useNodeConnections, useUpdateNodeInternals } from '@xyflow/react';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import type { IfWorkflowNode } from '../../types/workflow.types';
import { AggregatorBadge } from '../AggregatorBadge/AggregatorBadge';
import { NodeShell } from '../NodeShell/NodeShell';

export function IfOperatorNode({ id, data, selected, dragging }: NodeProps<IfWorkflowNode>) {
	const core = useCoreWorkflow();
	const parallel = core && data.coreBranches;
	const { t } = useI18n('workflow');

	return (
		<NodeShell
			id={id}
			data={data}
			selected={selected}
			rightAdd={{
				action: { sourceNodeId: id, sourceHandle: 'false', direction: 'right' },
				showAlways: !!data.rightLeaf,
				lineVisible: !!data.rightLeaf,
			}}
			bottomAdd={{
				action: { sourceNodeId: id, sourceHandle: 'true', direction: 'bottom' },
				showAlways: !!data.bottomLeaf,
				lineVisible: !!data.bottomLeaf,
			}}
		>
			<div className='ifNode'>
				<div className={parallel ? 'operatorInnerText coreParallelTitle' : 'operatorInnerText'}>{parallel ? 'Parallel' : t('node.if')}</div>
			</div>
			<AggregatorBadge
				dataAggregator={data.dataAggregator}
				testId={`workflow-node-aggregator-${id}`}
				suppressTooltip={dragging || data.isAnyNodeDragging}
				onOpenAggregatorEditor={() => data.onOpenAggregatorEditor?.(id)}
			/>
			<div className={`ifContinueLabel ${data.testRunActiveBranch === 'continue' ? 'ifBranchLabelActive' : ''}`}>{t('node.branchContinue')}</div>
			{(!core || data.bottomLeaf) && <div className={`ifTrueLabel ${data.testRunActiveBranch === 'true' ? 'ifBranchLabelActive' : ''}`}>{parallel ? '1' : t('node.branchTrue')}</div>}

			{core && <CoreBranchControls id={id} data={data} />}
			<Handle id='left' type='target' position={Position.Left} className='handleInvisible' />
			<Handle id='top' type='target' position={Position.Top} className='handleInvisible' />
			<Handle id='false' type='source' position={Position.Right} className='handleInvisible' />
			<Handle id='true' type='source' position={Position.Bottom} className='handleInvisible' />
		</NodeShell>
	);
}

function CoreBranchControls({ id, data }: Pick<NodeProps<IfWorkflowNode>, 'id' | 'data'>) {
	const { t } = useI18n('workflow');
	const connections = useNodeConnections({ id, handleType: 'source' });
	const occupied = new Set(connections.map(edge => edge.sourceHandle));
	const count = data.coreBranches ? Math.max(data.coreBranches, ...connections.map(edge =>
		edge.sourceHandle?.startsWith('branch-') ? Number(edge.sourceHandle.slice(7)) + 1 : 0)) : 1;
	const updateNodeInternals = useUpdateNodeInternals();
	useEffect(() => { updateNodeInternals(id); }, [count, id, updateNodeInternals]);

	const handles = Array.from({ length: count }, (_, i) => 'branch-' + (i + 1));
	const empty = handles.filter(handle => !occupied.has(handle));
	return <>
		{handles.map(handle => <Handle key={handle} id={handle} type="source"
			position={Position.Bottom} className="handleInvisible" />)}
		{data.onAddStep && !data.dragGhost && !data.dropPlaceholder && empty.map((sourceHandle, index) => {
			const number = Number(sourceHandle.slice(7)) + 1;
			const adding = !!data.coreBranches && number > count;
			const label = adding ? t('auth:wf.addBranch') : data.coreBranches ? String(number) : 'else';
			return <button key={sourceHandle} type="button"
				className={`addTrigger always nodrag nopan coreBranchTrigger ${adding ? 'coreNewBranch' : ''}`}
				style={{ width: adding ? 110 : 90 + index * 50 }}
				disabled={data.lockVisibleAddControls}
				onDoubleClick={event => event.stopPropagation()}
				onClick={event => {
					event.stopPropagation();
					data.onAddStep?.({ sourceNodeId: id, sourceHandle, direction: 'bottom' });
				}}>
				<span className="addLine" style={{ zIndex: -1 }} />
				<span className="coreBranchLabel">{label}</span>
				<span className="addCircle"><Plus size={14} /></span>
			</button>;
		})}
	</>;
}
