import type { CSSProperties } from 'react';
import { Handle, Position, type NodeProps } from '@xyflow/react';
import type { ViewLane, ViewStepNodeModel } from '../model/viewElements.types';
import { ViewStepCard } from './ViewStepCard';
import { ViewStepCircle, ViewStepPill } from './ViewStepCompact';

function ViewHandles() {
	return <>
		<Handle id='left' type='target' position={Position.Left} className='handleInvisible' />
		<Handle id='top' type='target' position={Position.Top} className='handleInvisible' />
		<Handle id='right' type='source' position={Position.Right} className='handleInvisible' />
		<Handle id='bottom' type='source' position={Position.Bottom} className='handleInvisible' />
		<Handle id='link-in' type='target' position={Position.Top} className='handleInvisible' />
		<Handle id='link-out' type='source' position={Position.Top} className='handleInvisible' />
	</>;
}

export function ViewStepNode({ data, selected }: NodeProps<ViewStepNodeModel>) {
	const { shape, step, diff } = data;
	const style = { '--view-accent': data.accent ?? 'transparent' } as CSSProperties;
	const className = ['workflowViewNode', `workflowViewNode--${shape}`,
		selected ? 'workflowViewNodeSelected' : '',
		diff ? `workflowViewNode--diff-${diff}` : '',
		step.node.data.hasError ? 'workflowViewNodeError' : ''].filter(Boolean).join(' ');

	return <div className={className} style={style} data-testid={`workflow-view-step-${step.id}`}>
		{shape === 'card' && <ViewStepCard data={data} />}
		{shape === 'pill' && <ViewStepPill data={data} />}
		{shape === 'circle' && <ViewStepCircle data={data} />}
		<ViewHandles />
	</div>;
}

/** A swimlane band: one per system, drawn behind its steps and their edges. */
export function ViewLaneBand({ lane }: { lane: ViewLane }) {
	return <div className='workflowViewLane'
		style={{ transform: `translate(${lane.x}px, ${lane.y}px)`, width: lane.width, height: lane.height }}>
		<span className='workflowViewLaneLabel'>
			<i className='workflowViewSwatch' style={{ background: lane.system.color }} />
			{lane.system.label}
		</span>
	</div>;
}
