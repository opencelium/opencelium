import { useMethodContext } from '../../../providers/MethodContext';
import { selectWindowStyle, useWorkflowViewStore } from '../../../views/workflowViewStore';
import { HeaderFieldsView } from '../body-editor/fields-view/HeaderFieldsView';
import { LegacyRequestJsonEditor } from '../shared/LegacyRequestJsonEditor/LegacyRequestJsonEditor';

type Props = { readOnly?: boolean };

/** The dialog keeps the JSON editor; a docked window lists the headers as rows. */
export function HeaderEditor({ readOnly }: Props) {
  const { method } = useMethodContext();
  const isDocked = useWorkflowViewStore((state) => selectWindowStyle(state) !== 'modal');
  if (isDocked) return <HeaderFieldsView readOnly={readOnly} />;

  return (
    <LegacyRequestJsonEditor
      readOnly={readOnly}
      messageProperty='header'
      source={(method.request.header || {}) as Record<string, unknown>}
    />
  );
}
