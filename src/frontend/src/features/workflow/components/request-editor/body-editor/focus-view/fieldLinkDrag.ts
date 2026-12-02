import type { DragEvent } from 'react';

// Its own type, so only a source field can be dropped on a body field — not text dragged from anywhere.
const FIELD_LINK_TYPE = 'application/x-opencelium-field-link';

export const startFieldLinkDrag = (event: DragEvent<HTMLElement>, reference: string) => {
	event.dataTransfer.effectAllowed = 'copy';
	event.dataTransfer.setData(FIELD_LINK_TYPE, reference);
	// Also as text, so the link can be dropped into a text input as written.
	event.dataTransfer.setData('text/plain', reference);
};

/** Whether a drag carries a field link; its value is readable only on drop. */
export const isFieldLinkDrag = (event: DragEvent<HTMLElement>) => event.dataTransfer.types.includes(FIELD_LINK_TYPE);

export const readFieldLinkDrop = (event: DragEvent<HTMLElement>) => event.dataTransfer.getData(FIELD_LINK_TYPE) || null;
