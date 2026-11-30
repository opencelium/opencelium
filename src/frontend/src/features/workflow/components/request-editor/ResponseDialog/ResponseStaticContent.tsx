import type React from 'react';
import ReactJson from 'react-json-view';
import { useTheme } from '@shared/theme/hooks/useTheme';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { Collapse } from '@shared/ui/primitives/Collapse';
import type { CollapseItem } from '@shared/ui/primitives/Collapse/Collapse.types';
import type { WorkflowNodeModel } from '../../../types/workflow.types';
import type { MethodResponse } from '../../../types/connection';

const PatchedReactJson = ReactJson as unknown as React.ComponentType<Record<string, unknown>>;

/** The sample success and fail responses configured for the method, side by side. */
export function ResponseStaticContent({ node }: { node: WorkflowNodeModel }) {
	const { t } = useI18n('workflow');
	const { themeMode } = useTheme();
	const response = node.data.methodConfig?.response;
	const rjvTheme = themeMode === 'dark' ? 'twilight' : 'rjv-default';

	const renderJson = (src: unknown) => (
		<div className="responseJsonWrap">
			<PatchedReactJson
				name={false}
				src={(src && typeof src === 'object' ? src : {}) as Record<string, unknown>}
				collapsed={false}
				enableClipboard={false}
				displayDataTypes={false}
				displayObjectSize={false}
				onEdit={false}
				onAdd={false}
				onDelete={false}
				theme={rjvTheme}
				style={{ background: 'transparent', fontSize: 13, wordBreak: 'break-word', padding: '4px 0' }}
			/>
		</div>
	);

	const headerItems = (result?: MethodResponse): CollapseItem[] => [
		{ key: 'header', label: t('methodConfig.header'), content: renderJson(result?.header ?? {}) },
	];
	const bodyItems = (result?: MethodResponse): CollapseItem[] => [
		{ key: 'body', label: t('methodConfig.body'), content: renderJson(result?.body?.fields ?? {}) },
	];

	const column = (title: string, result?: MethodResponse) => (
		<div className="responseColumn">
			<div className="responseColumnTitle">{title}</div>
			<div className="responseStatusField">
				<div className="responseStatusLabel">{t('response.status')}</div>
				<div className="responseStatusValue">{result?.status ?? ''}</div>
			</div>
			<Collapse items={headerItems(result)} defaultActiveKeys={[]} />
			<Collapse items={bodyItems(result)} defaultActiveKeys={['body']} />
		</div>
	);

	return (
		<div className="responseColumns" data-testid="workflow-response-dialog">
			{column(t('response.success'), response?.success)}
			{column(t('response.fail'), response?.fail)}
		</div>
	);
}
