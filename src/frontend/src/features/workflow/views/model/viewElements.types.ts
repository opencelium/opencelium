import type { Edge, Node } from '@xyflow/react';
import type { NodeBindingSummary } from '../../lens/bindingLens.types';
import type { ViewDirection, ViewNodeContent, ViewNodeShape, VersionDiffStatus } from '../workflowView.types';
import type { JointRejectionReason } from '../../utils/jumpValidator';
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
	/** The step's part while a jump is being drawn: its source, a target it may take, or one it may not. */
	joint: ViewJointMark | null;
};

export type ViewJointMark =
	| { kind: 'source' }
	| { kind: 'candidate' }
	| { kind: 'invalid'; reason: JointRejectionReason; blockingLabel?: string };

/** A swimlane band in flow coordinates (top-left corner), drawn behind the edges. */
export type ViewLane = { system: ViewSystem; x: number; y: number; width: number; height: number };

/** A step's open note, shown above its card as on the flow canvas. */
export type ViewCommentNodeData = { anchorId: string; commentNodeId: string; text: string };

export type ViewStepNodeModel = Node<ViewStepNodeData, 'view-step'>;
export type ViewCommentNodeModel = Node<ViewCommentNodeData, 'view-comment'>;
export type ViewNodeModel = ViewStepNodeModel | ViewCommentNodeModel;

export type ViewEdgeModel = Edge<{ isLink?: boolean }>;
