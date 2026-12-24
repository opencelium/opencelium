package io.opencelium.core.workflow.store;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.workflow.rules.WorkflowRules;

/**
 * The draft of a workflow in the form that the database keeps. Each key and each value has the form that
 * {@link StoredJson} gives it, at each depth, and a read gives the key and the value of the body again.
 *
 * @param nodes  the nodes by alias
 * @param order  the entries of the order
 * @param layout the drawing data by alias; {@code null} for a draft without a layout
 */
record StoredDraft(Document nodes, List<Document> order, Document layout) {

	/** The largest document of the database: 16 MB. */
	private static final int MAX_DOCUMENT_BYTES = 16 * 1024 * 1024;

	/**
	 * The bytes of a document that a draft leaves free for the other fields of its workflow: 1 MB. The name, the
	 * description and the settings need 10 KB or less. The rest is for the fields that core adds to a stored workflow, most
	 * of all for the ACL entries: no share measures the document, so the space must be sufficient for each later share.
	 */
	private static final int BYTES_OF_THE_OTHER_FIELDS = 1024 * 1024;

	/**
	 * @param draft the field {@code draft} of the body of a workflow without an error, so the database can keep each
	 *              key and each value as it is
	 * @return the stored form, with each key and each value
	 */
	static StoredDraft of(Map<String, ?> draft) {
		Document stored = (Document) StoredJson.toStored(draft);
		return new StoredDraft(stored.get(WorkflowRules.NODES, Document.class),
				stored.getList(WorkflowRules.ORDER, Document.class), stored.get(WorkflowRules.LAYOUT, Document.class));
	}

	/**
	 * @return the draft as the JSON reader of a workflow gives it, with the keys and the values of the body that core
	 *         kept: a {@link Map} in the order of the body, a {@link List}, a {@link String}, a {@link Number} of
	 *         Java, a {@link Boolean} or {@code null}; no field {@code layout} for a draft without a layout
	 */
	Map<String, Object> toDraft() {
		Map<String, Object> draft = new LinkedHashMap<>();
		draft.put(WorkflowRules.NODES, StoredJson.fromStored(nodes));
		draft.put(WorkflowRules.ORDER, toOrder());
		if (layout != null) {
			draft.put(WorkflowRules.LAYOUT, StoredJson.fromStored(layout));
		}
		return draft;
	}

	/**
	 * @return only the nodes, each by its alias and with the keys and the values that {@link #toDraft} gives. An alias
	 *         starts with a letter, so its stored form is the alias itself.
	 */
	Map<String, Object> toNodes() {
		Map<String, Object> byAlias = new LinkedHashMap<>();
		nodes.forEach((alias, node) -> byAlias.put(alias, StoredJson.fromStored(node)));
		return byAlias;
	}

	/** @return only the entries of the order, with the keys and the values that {@link #toDraft} gives */
	List<?> toOrder() {
		return (List<?>) StoredJson.fromStored(order);
	}

	/**
	 * Tells if a document of the database has space for the draft and the other fields of its workflow. The database
	 * writes the index of each element of a list, so a long list of small numbers has many times the size of its JSON
	 * text. The method writes the draft to memory as the database client does, and counts the bytes. The names of the
	 * global variables count too, because a draft can name any number of them.
	 *
	 * @param globalVariables the names of the global variables that the nodes name, which the document also keeps
	 */
	boolean fitsIntoADocument(List<String> globalVariables) {
		Document parts = new Document(WorkflowRules.NODES, nodes).append(WorkflowRules.ORDER, order)
			.append(WorkflowRules.LAYOUT, layout)
			.append(WorkflowDocument.GLOBAL_VARIABLES, globalVariables);
		int bytes = new RawBsonDocument(parts, new DocumentCodec()).getByteLength();
		return bytes <= MAX_DOCUMENT_BYTES - BYTES_OF_THE_OTHER_FIELDS;
	}

	/** Only the number of nodes: a value of a node can be a credential, and a log line can show the text of a record. */
	@Override
	public String toString() {
		return "StoredDraft[nodes=" + nodes.size() + "]";
	}

}
