package io.opencelium.core.workflow.store;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.workflow.rules.WorkflowRules;

record StoredDraft(Document nodes, List<Document> order, Document layout) {

	private static final int MAX_DOCUMENT_BYTES = 16 * 1024 * 1024;

	/**
	 * Most of all for the ACL entries: a share does not measure the document, so each save must leave space for the
	 * later shares.
	 */
	private static final int BYTES_OF_THE_OTHER_FIELDS = 1024 * 1024;

	static StoredDraft of(Map<String, ?> draft) {
		Document stored = (Document) StoredJson.toStored(draft);
		return new StoredDraft(stored.get(WorkflowRules.NODES, Document.class),
				stored.getList(WorkflowRules.ORDER, Document.class), stored.get(WorkflowRules.LAYOUT, Document.class));
	}

	Map<String, Object> toDraft() {
		Map<String, Object> draft = new LinkedHashMap<>();
		draft.put(WorkflowRules.NODES, StoredJson.fromStored(nodes));
		draft.put(WorkflowRules.ORDER, toOrder());
		if (layout != null) {
			draft.put(WorkflowRules.LAYOUT, StoredJson.fromStored(layout));
		}
		return draft;
	}

	Map<String, Object> toNodes() {
		Map<String, Object> byAlias = new LinkedHashMap<>();
		// An alias starts with a letter, so its stored form is the alias itself.
		nodes.forEach((alias, node) -> byAlias.put(alias, StoredJson.fromStored(node)));
		return byAlias;
	}

	List<?> toOrder() {
		return (List<?>) StoredJson.fromStored(order);
	}

	/**
	 * The size limit of the body is not sufficient: the database writes the index of each element of a list, so a long
	 * list of small numbers has many times the size of its JSON text.
	 */
	boolean fitsIntoADocument(List<String> globalVariables) {
		Document parts = new Document(WorkflowRules.NODES, nodes).append(WorkflowRules.ORDER, order)
			.append(WorkflowRules.LAYOUT, layout)
			.append(WorkflowDocument.GLOBAL_VARIABLES, globalVariables);
		int bytes = new RawBsonDocument(parts, new DocumentCodec()).getByteLength();
		return bytes <= MAX_DOCUMENT_BYTES - BYTES_OF_THE_OTHER_FIELDS;
	}

	/**
	 * Only the number of nodes: a value of a node can be a credential, and a log line can show the text of a record.
	 */
	@Override
	public String toString() {
		return "StoredDraft[nodes=" + nodes.size() + "]";
	}

}
