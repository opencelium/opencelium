import { useState } from 'react';
import { Segmented } from 'antd';
import { Trans } from 'react-i18next';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Select } from '@shared/ui/primitives/Select';
import type { WorkflowBodyFormat } from '../../../types/request-config.types';
import type { PlaygroundSession } from '../../hooks/usePlaygroundSession';
import type { PlaygroundValues } from '../../hooks/usePlaygroundValues';
import { fromEditText, setBodyValue } from '../../model/bodyEdit';
import { buildBodyPreview, type LineEdit } from '../../model/bodyPreview';
import { buildXmlBodyPreview } from '../../model/xmlBodyPreview';
import { readBodyFields } from '../../model/collectPlaygroundInputs';
import { buildChipInputs } from '../../model/previewRequest';
import { BodyRawEditor } from './BodyRawEditor';
import { XmlBackendLimitsWarning } from '../../../components/request-editor/body-editor/xml/XmlBackendLimitsWarning/XmlBackendLimitsWarning';
import { BodyCodeView } from './BodyCodeView';
import { RequestBodyModeSwitch } from '../../../components/request-editor/body-editor/RequestBodyMode/RequestBodyModeSwitch';
import { NO_REQUEST_BODY, sendsRequestBody } from '../../../utils/requestBody';

type BodyMode = 'pretty' | 'raw';

const BODY_FORMATS: { value: WorkflowBodyFormat; labelKey: string }[] = [
	{ value: 'json', labelKey: 'requestPlayground.body.format.json' },
	{ value: 'xml', labelKey: 'requestPlayground.body.format.xml' },
	{ value: 'x-www-form-urlencoded', labelKey: 'requestPlayground.body.format.urlencoded' },
];

type Props = {
	session: PlaygroundSession;
	values: PlaygroundValues;
	missingKeys: string[];
	onSelectInput: (key: string) => void;
};

export function BodyTab({ session, values, missingKeys, onSelectInput }: Props) {
	const { t } = useI18n('workflow');
	const [mode, setMode] = useState<BodyMode>('pretty');
	const { config, draft, inputs, connector, setEdits } = session;
	const fields = readBodyFields(draft.request.body);
	const chipInputs = buildChipInputs({ inputs, values: values.values, connector, requestData: values.requestData });
	const hasBody = sendsRequestBody(config.body);
	const editValue = ({ path, raw }: LineEdit, text: string) => setEdits((current) =>
		({ ...current, body: setBodyValue(current.body ?? config.body, path, fromEditText(text, raw)) }));
	const setHasBody = (next: boolean) => setEdits((current) => ({ ...current, body: next ? {} : NO_REQUEST_BODY }));
	const emptyNote = config.bodyFormat === 'json'
		? t('requestPlayground.body.emptyObject') : t('requestPlayground.body.emptyBody');

	return (
		<div className='rpTabBody'>
			<div className='rpTabIntro rpTabIntro--body'>
				<RequestBodyModeSwitch hasBody={hasBody} testId='request-playground-body-presence' onChange={setHasBody} />
				{hasBody && <>
					<div className='rpBodyFormat'>
						<Select<WorkflowBodyFormat> value={config.bodyFormat} sortOptions={false}
							testId='request-playground-body-format'
							onChange={(bodyFormat) => setEdits((current) => ({ ...current, bodyFormat }))}
							options={BODY_FORMATS.map(({ value, labelKey }) => ({ value, label: t(labelKey) }))} />
					</div>
					<Segmented data-testid='request-playground-body-mode' value={mode}
						onChange={(next) => setMode(next as BodyMode)}
						options={[{ label: t('requestPlayground.body.pretty'), value: 'pretty' },
							{ label: t('requestPlayground.body.raw'), value: 'raw' }]} />
					{mode === 'pretty' && (
						<span className='rpHint rpPushEnd rpEllipsis'>
							<Trans ns='workflow' i18nKey='requestPlayground.body.hint' components={{ b: <b /> }} />
						</span>
					)}
				</>}
			</div>
			{hasBody && config.bodyFormat === 'xml' && <XmlBackendLimitsWarning body={fields} />}
			{!hasBody ? <div className='rpEmptyNote'>{t('requestBody.noneNote')}</div>
				: mode === 'raw'
				? <BodyRawEditor key={config.bodyFormat} body={config.body} format={config.bodyFormat}
					onChange={(body) => setEdits((current) => ({ ...current, body }))} />
				: fields && typeof fields === 'object' && Object.keys(fields).length > 0
					? <div className='rpCodeBox'>
						<BodyCodeView missingKeys={missingKeys} testId='request-playground-body' onSelect={onSelectInput}
							onEditValue={editValue}
							lines={config.bodyFormat === 'xml' ? buildXmlBodyPreview(fields, chipInputs)
								: buildBodyPreview(fields, chipInputs)} />
					</div>
					: <div className='rpEmptyNote'>{emptyNote}</div>}
		</div>
	);
}
