import type { Edge, Node } from '@xyflow/react';
import type { NodeBindingSummary } from '../../lens/bindingLens.types';
import type { ViewDirection, ViewNodeContent, ViewNodeShape, VersionDiffStatus } from '../workflowView.types';
import type { ViewStep } from './viewSteps';
import type { ViewSystem } from './useViewSystems';

export type ViewStepNodeData = {
	step: ViewStep;
	shape: ViewNodeShape;
	content: Record<ViewNodeContent, boolean>;
	system: ViewSystem;
	/** The card/pill accent; null leaves the step uncoloured. */
	accent: string | null;
	summary: NodeBindingSummary | null;
	diff: VersionDiffStatus | null;
	isCompact: boolean;
	direction: ViewDirection;
};

/** A swimlane band in flow coordinates (top-left corner), drawn behind the edges. */
export type ViewLane = { system: ViewSystem; x: number; y: number; width: number; height: number };

export type ViewStepNodeModel = Node<ViewStepNodeData, 'view-step'>;
export type ViewNodeModel = ViewStepNodeModel;

export type ViewEdgeModel = Edge<{ isLink?: boolean }>;
