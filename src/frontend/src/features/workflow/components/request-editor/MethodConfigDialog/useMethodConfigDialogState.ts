import { useCallback, useEffect, useMemo, useRef } from 'react';
import { clearConnection, setConnection, setFlowchart } from '../../../store/connection/connectionSlice';
import { createLegacyStore } from '../../../store';
import { buildEditorConnection } from '../editorConnection';
import { extractWorkflowMethodConfig } from '../legacyAdapter';
import { sortValue } from '../../../utils/workflowPage.utils';
import { toAuthoredMethodConfig } from '../../../utils/requestConfig';
import type { WorkflowMethodConfig } from '../../../types/request-config.types';
import type { MethodConfigDialogProps } from './MethodConfigDialog.types';

// Identity of the method config alone, on its *authored* subset
// (toAuthoredMethodConfig) with stable key order: each extraction re-derives the
// query-param rows and mints a fresh id for the editor's trailing template row,
// so raw equality would never hold even for an untouched dialog. Comparing the
// config on its own — rather than together with the field bindings — is what
// lets an enhancement-only edit close without also rewriting the graph.
const configIdentity = (config: WorkflowMethodConfig | null) =>
	JSON.stringify(sortValue(toAuthoredMethodConfig(config ?? undefined) ?? null) ?? null);

const bindingsIdentity = (fieldBindings: unknown) =>
	JSON.stringify(sortValue(fieldBindings ?? null) ?? null);

export function useMethodConfigDialogState({ open, node, mode, nodes, edges,
	fieldBindings, onFieldBindingsChange, onClose, onSave, onCommit }: MethodConfigDialogProps) {
	const store = useMemo(() => createLegacyStore(), []);
	const connection = useMemo(() => buildEditorConnection(nodes, edges ?? [], fieldBindings),
		[edges, fieldBindings, nodes]);
	const isPersistingRef = useRef(false);
	const activeSessionRef = useRef<string | null>(null);
	const activeNodeIdRef = useRef<string | null>(null);
	// Set while persistCurrentConfig closes the editor itself, so the close it
	// causes is not mistaken for a switch that still has to commit.
	const isClosingRef = useRef(false);
	// What this session started from, captured after the legacy store is seeded so
	// it already reflects the adapter's own normalisation. The two halves are
	// tracked separately because they are persisted independently on close.
	const baselineRef = useRef<{ config: string; bindings: string } | null>(null);
	const sessionKey = open && node ? `${node.id}:${mode ?? ''}` : null;

	const readSession = useCallback((nodeId: string) => {
		const currentConnection = store.getState().connection.connection;
		const config = extractWorkflowMethodConfig(currentConnection, nodeId);
		const bindings = currentConnection?.fieldBindings;
		const baseline = baselineRef.current;
		return {
			config,
			bindings,
			configChanged: !!config && (!baseline || configIdentity(config) !== baseline.config),
			bindingsChanged: !!baseline && bindingsIdentity(bindings) !== baseline.bindings,
		};
	}, [store]);

	// A docked editor can leave a session without closing — another step was
	// picked, another tab, or another panel took its place. The edit is committed
	// then, exactly as a close would save it; true when something was committed.
	const commitSession = useCallback((nodeId: string | null) => {
		if (!nodeId) return false;
		const { config, bindings, configChanged, bindingsChanged } = readSession(nodeId);
		if (configChanged && config) (onCommit ?? onSave)(nodeId, config, bindings);
		else if (bindingsChanged && Array.isArray(bindings)) onFieldBindingsChange?.(bindings);
		return configChanged || bindingsChanged;
	}, [onCommit, onFieldBindingsChange, onSave, readSession]);

	useEffect(() => {
		if (!open || !sessionKey || activeSessionRef.current === sessionKey) return;
		if (activeSessionRef.current) {
			const hasCommitted = commitSession(activeNodeIdRef.current);
			activeSessionRef.current = null;
			// Seed from the graph the commit produces, or the next save would
			// write the stale bindings back over it. That graph arrives as a new
			// `connection`, which re-runs this effect.
			if (hasCommitted) return;
		}
		activeSessionRef.current = sessionKey;
		activeNodeIdRef.current = node?.id ?? null;
		store.dispatch(setConnection(connection));
		store.dispatch(setFlowchart('workflow-flow'));
		const seeded = store.getState().connection.connection;
		baselineRef.current = node ? {
			config: configIdentity(extractWorkflowMethodConfig(seeded, node.id)),
			bindings: bindingsIdentity(seeded?.fieldBindings),
		} : null;
	}, [commitSession, connection, node, open, sessionKey, store]);

	useEffect(() => {
		if (open || !activeSessionRef.current) return;
		if (!isClosingRef.current) commitSession(activeNodeIdRef.current);
		isClosingRef.current = false;
		activeSessionRef.current = null;
		activeNodeIdRef.current = null;
		store.dispatch(clearConnection());
	}, [commitSession, open, store]);

	useEffect(() => () => { store.dispatch(clearConnection()); }, [store]);

	const persistCurrentConfig = useCallback(() => {
		if (!node || isPersistingRef.current) return;
		isPersistingRef.current = true;
		const activeElement = document.activeElement;
		if (activeElement instanceof HTMLElement) activeElement.blur();
		requestAnimationFrame(() => {
			const { config, bindings, configChanged, bindingsChanged } = readSession(node.id);
			isClosingRef.current = true;
			// The whole session leaves in one shot. Reporting the halves as they
			// happen would publish a half-applied edit — a reference's binding
			// before the body field that holds it, say — which reads downstream (the
			// dirty flag, the change history) as two unrelated edits.
			if (configChanged && config) onSave(node.id, config, bindings);
			else {
				// Nothing to save on the node, but a script edit still has to land.
				if (bindingsChanged && Array.isArray(bindings)) onFieldBindingsChange?.(bindings);
				onClose();
			}
			isPersistingRef.current = false;
		});
	}, [node, onClose, onFieldBindingsChange, onSave, readSession]);

	return { store, persistCurrentConfig };
}
