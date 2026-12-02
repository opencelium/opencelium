export type FocusProperty = 'body' | 'header';

/** Where a focus view's own wording lives: "body field" for the body, "header" for the headers. */
export const focusTextPrefix = (property: FocusProperty) =>
	property === 'body' ? 'bodyFields.focus' : 'headerFields.focus';
