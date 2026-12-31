package io.opencelium.core.workflow.shared;

import java.util.List;
import java.util.Map;

import org.bson.Document;

public record StoredDraft(Document nodes, List<Document> order, Document layout) {

	public static StoredDraft of(Map<String, ?> draft) {
		throw new UnsupportedOperationException();
	}

	public Map<String, Object> toDraft() {
		throw new UnsupportedOperationException();
	}

	public boolean fitsIntoADocument(List<String> globalVariables) {
		throw new UnsupportedOperationException();
	}

}
