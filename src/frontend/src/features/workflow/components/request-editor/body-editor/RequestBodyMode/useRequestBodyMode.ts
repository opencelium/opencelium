import { useDispatch } from 'react-redux';
import { useI18n } from '@shared/i18n/hooks/useI18n';
import { useConfirm } from '@shared/ui/confirm/ConfirmDialogContext';
import { useMethodContext } from '../../../../providers/MethodContext';
import { updatePayload } from '../../../../store/connection/connectionSlice';
import { NO_REQUEST_BODY, sendsRequestBody, toConfigBody } from '../../../../utils/requestBody';
import { hasBodyContent } from './requestBodyContent';

/**
 * Whether the step sends a body, and the switch between the two. Removing a body that has fields
 * is confirmed first: its fields and the references bound to them go with it.
 */
export function useRequestBodyMode() {
	const { method } = useMethodContext();
	// the method dialog's own store holds the request being edited; the dialog saves from it
	const dispatch = useDispatch();
	const confirm = useConfirm();
	const { t } = useI18n('workflow');
	const fields = toConfigBody(method.request.body);
	const hasBody = sendsRequestBody(fields);

	const setHasBody = async (next: boolean) => {
		if (next === hasBody) return;
		if (!next && hasBodyContent(fields) && !await confirm({
			title: t('requestBody.removeConfirm.title'),
			message: t('requestBody.removeConfirm.message'),
		})) return;
		dispatch(updatePayload({ methodId: method.id, newFields: next ? {} : NO_REQUEST_BODY, messageProperty: 'body' }));
	};

	return { hasBody, setHasBody };
}
