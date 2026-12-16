import type { WorkflowMethodConfig } from '../types/request-config.types';

// `body: null` on a method config means the request is sent without a body; `{}` is a body, an
// empty JSON object. The backend sends no body exactly when the fields of the stored body are null
// (OperationExMapper.getRequestBody), so null is kept as it is through loading and saving.
export const NO_REQUEST_BODY = null;

export const sendsRequestBody = (body: unknown): boolean => body !== NO_REQUEST_BODY;

/** The fields of a stored request body as a method config keeps them: null when it sends none. */
export const toConfigBody = (body: { fields?: unknown } | null | undefined): unknown =>
	body?.fields ?? NO_REQUEST_BODY;

/** The body a config sends. A config that never set one sends `{}`, as every step did before. */
export const readConfigBody = (config: Partial<Pick<WorkflowMethodConfig, 'body'>> | undefined): unknown =>
	config?.body === undefined ? {} : config.body;

const BODILESS_METHODS = new Set(['GET', 'HEAD']);

/**
 * The body of a new step: the one its API definition gives, else none for GET and HEAD, which
 * servers may refuse with a body, and `{}` for the other methods as before.
 */
export const defaultRequestBody = (method: string | undefined, fields: unknown): unknown =>
	fields ?? (BODILESS_METHODS.has((method || 'GET').toUpperCase()) ? NO_REQUEST_BODY : {});
