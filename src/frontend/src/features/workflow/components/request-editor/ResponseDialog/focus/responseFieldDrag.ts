import type { DragEvent } from 'react';

// Its own type, so a response field dragged over the body view's drop targets (which take field links) is not taken.
const MIME = 'application/x-opencelium-response-field';

/** Starts dragging a response field; the drop links the selected field, which the drag start selects. */
export const startResponseFieldDrag = (event: DragEvent, key: string) => {
	event.dataTransfer.setData(MIME, key);
	event.dataTransfer.effectAllowed = 'link';
};

export const isResponseFieldDrag = (event: DragEvent) => event.dataTransfer.types.includes(MIME);
