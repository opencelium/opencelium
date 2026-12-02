import { useMemo } from 'react';
import { message } from 'antd';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { useConfirm } from '@shared/ui/confirm/ConfirmDialogContext';
import { notifyError } from '@shared/ui/feedback/notifyError';
import { useEditorWindowContext } from '../../../../editor-window/EditorWindowContext';
import type { WorkflowNodeModel } from '../../../../types/workflow.types';
import type { BodyFieldRow } from '../../body-editor/fields-view/bodyFieldRows';
import { editorTargetsOf } from '../../../../views/model/viewEditorTargets';
import { createMethodLabelByColor } from '../../../reference-chip/ReferenceSourceContext';
import { buildEditorConnection } from '../../editorConnection';
import { buildLinkTargets, linkReference, writeFieldLink, type LinkProperty, type LinkTargetStep } from './linkTargets';

const NO_NODES: WorkflowNodeModel[] = [];

// A value typed in is lost when a link takes its place; a link added to links, or an empty field, loses nothing.
const replacesTypedValue = (row: BodyFieldRow) =>
	row.value.kind === 'text' || row.value.kind === 'literal' || row.value.kind === 'variable';

/**
 * The later steps a response field can be linked into, and the linking itself:
 * written into the target step's request and saved at once, as its own editor would.
 */
export function useResponseLinking(node: WorkflowNodeModel) {
	const { t } = useI18n('workflow');
	const confirm = useConfirm();
	const context = useEditorWindowContext();
	const nodes = context?.nodes ?? NO_NODES;
	const edges = context?.edges;
	const fieldBindings = context?.fieldBindings;
	const commit = context?.commitMethodConfig;
	const { connection, targets, providerColor, methodLabel } = useMemo(() => {
		const built = buildEditorConnection(nodes, edges ?? [], fieldBindings);
		// A notification step's request is rebuilt from its settings on save, so a link written into it would not last.
		const editable = new Set(nodes.filter((item) => editorTargetsOf(item).includes('body')).map((item) => item.id));
		return {
			connection: built,
			targets: buildLinkTargets(built, node.id).filter((target) => editable.has(target.method.id)),
			providerColor: built.fromConnector.method.find((method) => method.id === node.id)?.color ?? '',
			methodLabel: createMethodLabelByColor(built.fromConnector.method),
		};
	}, [edges, fieldBindings, node.id, nodes]);

	const link = async (segments: string[], target: LinkTargetStep, property: LinkProperty, row: BodyFieldRow) => {
		if (!commit || !providerColor) return;
		const targetLabel = `${target.method.label || target.method.name} · ${[...row.namespace, row.name].join('.')}`;
		if (replacesTypedValue(row) && !await confirm({
			title: t('responseFields.replaceValue.title'),
			message: t('responseFields.replaceValue.message', { target: targetLabel }),
		})) return;
		const result = writeFieldLink(connection, target.method.id, property, row,
			linkReference(providerColor, segments, target));
		if (!result) {
			notifyError(t('responseFields.linkFailed'));
			return;
		}
		commit(target.method.id, result.config, result.fieldBindings);
		message.success(t('responseFields.linked', { target: targetLabel }));
	};

	return { targets, canLink: !!commit && !!providerColor, link, methodLabel };
}
