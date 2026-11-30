export type WorkflowViewMode = 'flow' | 'detail' | 'data' | 'list' | 'swimlanes' | 'versions' | 'custom';

/** The modes drawn by the read-only view canvas rather than by the editable flow. */
export type WorkflowCanvasViewMode = Extract<WorkflowViewMode, 'detail' | 'swimlanes' | 'versions' | 'custom'>;

export type ViewNodeShape = 'circle' | 'pill' | 'card';

export type ViewNodeContent = 'logo' | 'verb' | 'url' | 'links' | 'comments';

/** 'status' colours a step by its connector's last health check. */
export type ViewColoring = 'system' | 'status' | 'none';

export type ViewDensity = 'compact' | 'normal';

export type ViewDirection = 'horizontal' | 'vertical';

export type ViewEdges = 'flow' | 'flow-and-links' | 'links';

export type CustomViewConfig = {
	shape: ViewNodeShape;
	content: Record<ViewNodeContent, boolean>;
	coloring: ViewColoring;
	density: ViewDensity;
	direction: ViewDirection;
	edges: ViewEdges;
};

export type CustomViewPreset = 'standard' | 'review' | 'operations' | 'compact';

export type VersionDiffStatus = 'added' | 'changed' | 'removed';

export type SavedCustomView = { id: string; name: string; config: CustomViewConfig };

/** How a step's editors open: today's modal dialog, or one of the surfaces that keep the canvas visible. */
export type EditorWindowStyle = 'modal' | 'inspector' | 'drawer' | 'popover' | 'focus';
