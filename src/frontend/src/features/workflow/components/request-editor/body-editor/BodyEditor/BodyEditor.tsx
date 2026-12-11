import { useMethodContext } from '../../../../providers/MethodContext';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Empty } from '@shared/ui/primitives/Empty';
import { LegacyRequestJsonEditor } from '../../shared/LegacyRequestJsonEditor/LegacyRequestJsonEditor';
import { XmlBodyEditor } from '../XmlBodyEditor/XmlBodyEditor';
import { GraphQlBodyEditor } from '../graphql/GraphQlBodyEditor';
import { RequestBodyModeSwitch } from '../RequestBodyMode/RequestBodyModeSwitch';
import { useRequestBodyMode } from '../RequestBodyMode/useRequestBodyMode';
import type { BodyEditorProps } from './BodyEditor.types';
import './BodyEditor.css';

export function BodyEditor({ readOnly }: BodyEditorProps) {
  const { method } = useMethodContext();
  const { t } = useI18n('workflow');
  const { hasBody, setHasBody } = useRequestBodyMode();

  if (method.request.body?.data === 'graphql') {
    // GraphiQL reads the initial query and variables only when it mounts, so another method gets a fresh editor.
    return <GraphQlBodyEditor key={method.id} readOnly={readOnly} />;
  }

  const editor = method.request.body?.format === 'xml'
    ? <XmlBodyEditor readOnly={readOnly} />
    : (
      <LegacyRequestJsonEditor
        readOnly={readOnly}
        messageProperty='body'
        source={(method.request.body?.fields || {}) as Record<string, unknown>}
      />
    );

  return (
    <div className="requestBodyFrame">
      <div className="requestBodyToolbar">
        <RequestBodyModeSwitch hasBody={hasBody} isDisabled={readOnly} testId="workflow-request-body-mode"
          onChange={(next) => void setHasBody(next)} />
        {!hasBody && <span className="requestBodyToolbarHint">{t('requestBody.noneHint')}</span>}
      </div>
      <div className="requestBodyContent">
        {hasBody ? editor : <Empty description={t('requestBody.noneNote')} />}
      </div>
    </div>
  );
}
