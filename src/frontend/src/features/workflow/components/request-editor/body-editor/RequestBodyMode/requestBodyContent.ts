/** Whether removing this body would throw away something the user wrote. */
export const hasBodyContent = (fields: unknown): boolean => {
	if (fields === null || fields === undefined) return false;
	if (Array.isArray(fields)) return fields.length > 0;
	if (typeof fields === 'object') return Object.keys(fields).length > 0;
	return String(fields).trim() !== '';
};
