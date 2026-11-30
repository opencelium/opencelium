import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Select } from '@shared/ui/primitives/Select';
import { Tooltip } from '@shared/ui/primitives/Tooltip';
import type { EditorWindowStyle } from '../views/workflowView.types';
import { useWorkflowViewStore } from '../views/workflowViewStore';

const STYLES: EditorWindowStyle[] = ['modal', 'inspector', 'drawer', 'popover', 'focus'];

/** How a step's editors open, chosen per viewer and kept across visits. */
export function EditorWindowStyleSelect() {
	const { t } = useI18n('workflow');
	const windowStyle = useWorkflowViewStore((state) => state.windowStyle);
	const setWindowStyle = useWorkflowViewStore((state) => state.setWindowStyle);

	return <Tooltip content={t(`editorWindow.descriptions.${windowStyle}`)}>
		<div className='editorWindowStyleSelect'>
			<Select<EditorWindowStyle> value={windowStyle} sortOptions={false} onChange={setWindowStyle}
				testId='workflow-editor-window-style-select'
				options={STYLES.map((style) => ({ value: style, label: t(`editorWindow.styles.${style}`) }))} />
		</div>
	</Tooltip>;
}
