package io.opencelium.core.workflow.store;

import java.util.List;
import java.util.Map;

import org.bson.Document;

/**
 * The draft of a workflow in the form that the database keeps. Each key and each value has the form that
 * {@code StoredJson} gives it, at each depth, and a read gives the key and the value of the body again.
 *
 * @param nodes  the nodes by alias
 * @param order  the entries of the order
 * @param layout the drawing data by alias; {@code null} for a draft without a layout
 */
record StoredDraft(Document nodes, List<Document> order, Document layout) {

	/**
	 * @param draft the field {@code draft} of the body of a workflow without an error, so the database can keep each
	 *              key and each value as it is
	 * @return the stored form, with each key and each value
	 */
	static StoredDraft of(Map<String, ?> draft) {
		throw new UnsupportedOperationException("StoredDraft.of");
	}

	/**
	 * @return the draft as the JSON reader of a workflow gives it, with the keys and the values of the body that core
	 *         kept: a {@link Map} in the order of the body, a {@link List}, a {@link String}, a {@link Number} of
	 *         Java, a {@link Boolean} or {@code null}; no field {@code layout} for a draft without a layout
	 */
	Map<String, Object> toDraft() {
		throw new UnsupportedOperationException("StoredDraft.toDraft");
	}

}
