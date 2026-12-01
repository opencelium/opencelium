import { createContext, useContext } from 'react';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../types/workflow.types';
import type { ViewEditorTarget } from '../views/model/viewEditorTargets';

export type EditorWindowContextValue = {
	/** Opens one of the step's editors, the way its context menu does — what a tab click runs. */
	openEditor: (nodeId: string, target: ViewEditorTarget) => void;
	/** The graph, for the field-link counts on the tabs. */
	nodes: WorkflowNodeModel[];
	edges: WorkflowEdgeModel[];
	fieldBindings?: readonly unknown[];
};

export const EditorWindowContext = createContext<EditorWindowContextValue | null>(null);

export const useEditorWindowContext = () => useContext(EditorWindowContext);
