import { useCallback, useMemo } from 'react';
import { isGlobalReference } from '@entities/globalVariable/lib/globalReference';
import { BodyPointer } from '../../body-editor/BodyPointer/BodyPointer';
import { BodyWebhookReference } from '../../body-editor/BodyWebhookReference/BodyWebhookReference';
import { BodyGlobalReference } from '../../body-editor/BodyReferenceMenu/BodyGlobalReference';
import { InlineBodyReferenceEditor } from '../../body-editor/InlineBodyReferenceEditor/InlineBodyReferenceEditor';
import { extractWebhookValue, webhookSnippet } from '../../body-editor/bodyWebhook';
import { mergeReferenceValue } from '../../body-editor/bodyValue';
import { splitReferences } from '../../body-editor/bodyReference';
import type { useRequestObjectEditor } from '../useRequestObjectEditor';
import type { JsonGlobalComponent, LegacyRequestJsonEditorProps } from './LegacyRequestJsonEditor.types';
import { findReferencedField, isString, removeWebhookSnippet } from './legacyRequestJsonEditor.utils';

type Params = LegacyRequestJsonEditorProps & {
	methodId: string;
	editor: ReturnType<typeof useRequestObjectEditor>;
};

export function useLegacyJsonComponents({ messageProperty, source, readOnly,
	methodId, editor }: Params) {
	const updateReferencedField = useCallback((matcher: (value: string) => string | null) => {
		const match = findReferencedField(source, matcher);
		if (!match) return;
		editor.syncSource({ updated_src: match.updatedSource, existing_src: source,
			namespace: match.namespace, name: match.name, existing_value: match.existingValue,
			new_value: match.newValue });
	}, [editor, source]);
	const removePointer = useCallback((pointer: string, pointers: string[]) => {
		const target = pointers.map((item) => item.trim()).filter(Boolean);
		updateReferencedField((value) => {
			const refs = splitReferences(value);
			if (refs.length !== target.length || !refs.every((item, index) => item === target[index])) return null;
			const index = refs.findIndex((item) => item === pointer);
			return index < 0 ? null : refs.filter((_, itemIndex) => itemIndex !== index).join(';');
		});
	}, [updateReferencedField]);
	const editPointer = useCallback((pointer: string, pointers: string[], reference: string) => {
		const target = pointers.map((item) => item.trim()).filter(Boolean);
		updateReferencedField((value) => {
			const refs = splitReferences(value);
			if (refs.length !== target.length || !refs.every((item, index) => item === target[index])) return null;
			const index = refs.findIndex((item) => item === pointer);
			return index < 0 ? null : refs.map((item, itemIndex) => itemIndex === index ? reference : item).join(';');
		});
	}, [updateReferencedField]);
	const pointerComponent = useMemo(() => ({ id: `${methodId}_${messageProperty}_pointer`,
		getComponent: (params: Record<string, unknown>) => {
			const pointer = String(params.pointer || '');
			const pointers = Array.isArray(params.pointers) ? params.pointers.filter(isString) : [];
			if (isGlobalReference(pointer)) return <BodyGlobalReference reference={pointer}
				connection={readOnly ? undefined : editor.connection ?? undefined}
				currentMethod={readOnly ? undefined : editor.method}
				onEdit={readOnly ? undefined : (reference) => editPointer(pointer, pointers, reference)}
				onRemove={readOnly ? undefined : () => removePointer(pointer, pointers)} />;
			return <BodyPointer pointer={pointer} pointers={pointers}
				submitEdit={params.submitEdit as (() => void) | undefined}
				onClick={params.onClick as ((event?: unknown) => void) | undefined}
				onRemove={removePointer} onEdit={readOnly ? undefined : editPointer}
				connection={readOnly ? undefined : editor.connection ?? undefined}
				currentMethod={readOnly ? undefined : editor.method} />;
		} }),
		[editor.connection, editor.method, editPointer, messageProperty, methodId, readOnly, removePointer]);
	const replaceWebhook = useCallback((webhook: string, reference: string) => {
		const snippet = webhookSnippet(webhook);
		updateReferencedField((value) => value.includes(snippet) ? value.replace(snippet, reference) : null);
	}, [updateReferencedField]);
	const webhookComponent = useMemo(() => ({ id: `${methodId}_${messageProperty}_webhook`,
		getComponent: (params: Record<string, unknown>) => <BodyWebhookReference
			webhook={extractWebhookValue(String(params.webhook || ''))}
			connection={readOnly ? undefined : editor.connection ?? undefined}
			currentMethod={readOnly ? undefined : editor.method}
			onEdit={readOnly ? undefined : replaceWebhook}
			onRemove={readOnly ? undefined : (webhook) => updateReferencedField((value) => removeWebhookSnippet(value, webhook))} /> }),
		[editor.connection, editor.method, messageProperty, methodId, readOnly, replaceWebhook, updateReferencedField]);
	// The vendored view asks `merge` how a picked reference joins the field's value; its own rule
	// appended only to a value with a method reference, so a lone global was overwritten.
	const referenceComponent = useMemo(() => ({ id: `${methodId}_${messageProperty}_reference`,
		self: { current: {} }, merge: mergeReferenceValue, getComponent: (params: Record<string, unknown>) => {
			if (!editor.connection) return null;
			const meta = params.ReferenceComponent as { self?: { current?: unknown } } | undefined;
			if (meta?.self) meta.self.current = true;
			return <InlineBodyReferenceEditor referenceId={`${methodId}_${messageProperty}_reference`}
				connection={editor.connection} currentMethod={editor.method}
				submitEdit={params.submitEdit as () => void}
				onClose={params.editCancel as (() => void) | undefined} />;
		} }), [editor.connection, editor.method, messageProperty, methodId]);
	const globalComponent = useMemo<JsonGlobalComponent>(() => ({ id: `${methodId}_${messageProperty}_global`,
		matches: (value) => typeof value === 'string' && isGlobalReference(value),
		getComponent: (params) => {
			const reference = String(params.value || '');
			const replace = (next: string) => updateReferencedField((value) => value === reference ? next : null);
			return <BodyGlobalReference reference={reference}
				connection={readOnly ? undefined : editor.connection ?? undefined}
				currentMethod={readOnly ? undefined : editor.method}
				onEdit={readOnly ? undefined : replace} onRemove={readOnly ? undefined : () => replace('')} />;
		} }), [editor.connection, editor.method, messageProperty, methodId, readOnly, updateReferencedField]);
	return { pointerComponent, webhookComponent, referenceComponent, globalComponent };
}
