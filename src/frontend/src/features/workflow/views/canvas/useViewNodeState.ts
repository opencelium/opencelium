import { useMemo, useState } from 'react';
import type { NodeChange, XYPosition } from '@xyflow/react';
import type { ViewNodeModel } from '../model/viewElements.types';
import { useViewPositionsStore } from './viewPositionsStore';

type Size = { width: number; height: number };

const NO_SIZES: Record<string, Size> = {};
const NO_MOVES: Record<string, XYPosition> = {};

/**
 * What the canvas learns about the view's nodes after laying them out: their
 * measured sizes and, where steps can be moved, where they were dragged to.
 * Both hold per layout, since a new layout places every node afresh.
 *
 * The sizes are handed back because the view nodes are rebuilt on every graph
 * change (a selection included), and xyflow hides a node it has no size for
 * until it has measured it again — long enough for the second click of a
 * double-click to land on the pane.
 */
export const useViewNodeState = (layoutKey: string, nodes: ViewNodeModel[], isMovable: boolean) => {
	const [measured, setMeasured] = useState<{ key: string; sizes: Record<string, Size> }>({ key: layoutKey, sizes: {} });
	const sizes = measured.key === layoutKey ? measured.sizes : NO_SIZES;
	const moved = useViewPositionsStore((state) => state.moved[layoutKey] ?? NO_MOVES);
	const move = useViewPositionsStore((state) => state.move);

	const viewNodes = useMemo(() => nodes.map((node) => {
		const size = sizes[node.id];
		const position = isMovable ? moved[node.id] : undefined;
		if (!size && !position && !isMovable) return node;
		return { ...node, draggable: isMovable, ...(size && { measured: size }), ...(position && { position }) };
	}), [isMovable, moved, nodes, sizes]);

	const onNodesChange = (changes: NodeChange<ViewNodeModel>[]) => {
		const resized: Record<string, Size> = {};
		const dragged: Record<string, XYPosition> = {};
		changes.forEach((change) => {
			if (change.type === 'dimensions' && change.dimensions) resized[change.id] = change.dimensions;
			if (isMovable && change.type === 'position' && change.position) dragged[change.id] = change.position;
		});
		if (Object.keys(dragged).length) move(layoutKey, dragged);
		if (!Object.keys(resized).length) return;
		setMeasured((current) => ({ key: layoutKey,
			sizes: { ...(current.key === layoutKey ? current.sizes : {}), ...resized } }));
	};

	return { viewNodes, onNodesChange };
};
