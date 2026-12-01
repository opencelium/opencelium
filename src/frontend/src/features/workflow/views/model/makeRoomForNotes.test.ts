import { describe, expect, it } from 'vitest';
import { makeRoomForNotes, NOTE_GAP } from './viewLayout';

const note = (height: number, isCollapsed = false) => ({ isCollapsed, size: { height } });

describe('makeRoomForNotes', () => {
	const positions = new Map([['a', { x: 0, y: 0 }], ['b', { x: 0, y: 190 }], ['c', { x: 290, y: 190 }], ['d', { x: 0, y: 380 }]]);

	it('moves the noted step\'s row and every row below it down by the note', () => {
		const moved = makeRoomForNotes(positions, [{ id: 'b', comment: note(120) }, { id: 'a', comment: null }]);
		expect([...moved.values()].map((point) => point.y)).toEqual([0, 190 + 120 + NOTE_GAP, 190 + 120 + NOTE_GAP,
			380 + 120 + NOTE_GAP]);
	});

	it('opens one gap for two notes in a row, as tall as the taller one', () => {
		const moved = makeRoomForNotes(positions, [{ id: 'b', comment: note(80) }, { id: 'c', comment: note(120) }]);
		expect(moved.get('d')?.y).toBe(380 + 120 + NOTE_GAP);
	});

	it('leaves the layout alone for minimized notes', () => {
		expect(makeRoomForNotes(positions, [{ id: 'b', comment: note(120, true) }])).toBe(positions);
	});
});
