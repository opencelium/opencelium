import { createContext, useContext } from 'react';
import type { ViewEditorTarget } from '../views/model/viewEditorTargets';

/** Lets a docked editor's tabs open the step's other editors, the way its context menu does. */
export const EditorWindowContext = createContext<((nodeId: string, target: ViewEditorTarget) => void) | null>(null);

export const useOpenEditorFromWindow = () => useContext(EditorWindowContext);
