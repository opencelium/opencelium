import { useCoreWorkflow } from '@entities/coreWorkflows/context';
import { useMemo } from 'react';
import { useGetConnectorsMetaQuery } from '@entities/connector/api/connectorApi';
import type { WorkflowEdgeModel, WorkflowNodeModel } from '../types/workflow.types';
import { buildWorkflowIssues } from './buildWorkflowIssues';
import { useWorkflowProblemText } from './useWorkflowProblemText';
import { useJsonPathEnvironment } from '../components/request-editor/body-editor/jsonPathEnvironment';
import { filterIssuesBySeverity } from './workflowProblems';

/**
 * The page-level view of the graph's problems, for the header badge and the problems
 * panel. Built from the page's graph state rather than the flow store (which the
 * minimap reads), so test-run failures are not part of it — they belong to the run,
 * which reports them in its own log.
 */
export const useWorkflowIssues = (nodes: WorkflowNodeModel[], edges: WorkflowEdgeModel[],
	fieldBindings: readonly unknown[] | undefined) => {
	const coreIssues = useCoreWorkflow()?.issues;
	const { data: liveHealth } = useGetConnectorsMetaQuery(undefined, { skip: !!coreIssues });
	const describe = useWorkflowProblemText();
	const jsonPathEnvironment = useJsonPathEnvironment();
	return useMemo(() => {
		if (coreIssues) return coreIssues;
		const issues = buildWorkflowIssues({ nodes, edges, fieldBindings, liveHealth, describe, jsonPathEnvironment });
		return {
			errors: filterIssuesBySeverity(issues, 'error'),
			warnings: filterIssuesBySeverity(issues, 'warning'),
			notices: filterIssuesBySeverity(issues, 'notice'),
		};
	}, [coreIssues, nodes, edges, fieldBindings, liveHealth, describe, jsonPathEnvironment]);
};

export type WorkflowIssueGroups = ReturnType<typeof useWorkflowIssues>;
