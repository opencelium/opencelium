package io.opencelium.core.workflow.shared;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;
import org.jspecify.annotations.Nullable;

import io.opencelium.core.tenant.json.StoredJson;

public record StoredDraft(Document nodes, List<Document> order, @Nullable Document layout) {

	public static final String NODES = "nodes";

	public static final String ORDER = "order";

	public static final String LAYOUT = "layout";

	/** The stored field next to the draft, which the size of a document counts too. */
	public static final String GLOBAL_VARIABLES = "globalVariables";

	private static final int MAX_DOCUMENT_BYTES = 16 * 1024 * 1024;

	/**
	 * Most of all for the ACL entries: a share does not measure the document, so each save must leave space for the
	 * later shares.
	 */
	private static final int BYTES_OF_THE_OTHER_FIELDS = 1024 * 1024;

	public static StoredDraft of(Map<String, ?> draft) {
		Document stored = (Document) StoredJson.toStored(draft);
		return new StoredDraft(stored.get(NODES, Document.class), stored.getList(ORDER, Document.class),
				stored.get(LAYOUT, Document.class));
	}

	public Map<String, Object> toDraft() {
		Map<String, Object> draft = new LinkedHashMap<>();
		draft.put(NODES, StoredJson.fromStored(nodes));
		draft.put(ORDER, toOrder());
		if (layout != null) {
			draft.put(LAYOUT, StoredJson.fromStored(layout));
		}
		return draft;
	}

	public Map<String, Object> toNodes() {
		Map<String, Object> byAlias = new LinkedHashMap<>();
		// An alias starts with a letter, so its stored form is the alias itself.
		nodes.forEach((alias, node) -> byAlias.put(alias, StoredJson.fromStored(node)));
		return byAlias;
	}

	public List<?> toOrder() {
		return (List<?>) StoredJson.fromStored(order);
	}

	/**
	 * The size limit of the body is not sufficient: the database writes the index of each element of a list, so a long
	 * list of small numbers has many times the size of its JSON text.
	 */
	public boolean fitsIntoADocument(List<String> globalVariables) {
		return fitsIntoADocument(new Document(GLOBAL_VARIABLES, globalVariables));
	}

	public boolean fitsIntoADocument(Document fieldsNextToTheDraft) {
		Document parts = new Document(NODES, nodes).append(ORDER, order).append(LAYOUT, layout);
		parts.putAll(fieldsNextToTheDraft);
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
