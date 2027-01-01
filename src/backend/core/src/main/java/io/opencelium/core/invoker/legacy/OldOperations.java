package io.opencelium.core.invoker.legacy;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.invoker.model.XmlElement;
import io.opencelium.core.invoker.names.OldOperationNames;

final class OldOperations {

	private static final String OPERATIONS = "operations";

	private static final String OPERATION = "operation";

	private static final String NAME = "name";

	private static final String BODY = "body";

	private static final String HEADER = "header";

	private static final char SEPARATOR = '.';

	private final Map<XmlElement, String> ids = new IdentityHashMap<>();

	private final Map<String, String> idsByName = new HashMap<>();

	private final Set<String> stepIds = new HashSet<>();

	OldOperations(XmlElement root) {
		FreeNames freeIds = new FreeNames(OldOperationNames.MAX_ID_LENGTH);
		for (XmlElement operations : root.children(OPERATIONS)) {
			for (XmlElement operation : operations.children(OPERATION)) {
				String name = operation.attribute(NAME);
				String id = freeIds.claim(OldOperationNames.idOf(name == null ? "" : name));
				ids.put(operation, id);
				if (name != null) {
					idsByName.putIfAbsent(name, id);
				}
			}
		}
	}

	String idOf(XmlElement operation) {
		return ids.get(operation);
	}

	boolean isStep(String id) {
		return stepIds.contains(id);
	}

	/**
	 * Also makes the operation an authentication step. The name of the operation ends at the first dot, as OpenCelium 5
	 * reads it, so an operation with a dot in its name has no reference.
	 */
	String stepReference(String reference) {
		int nameEnd = reference.indexOf(SEPARATOR);
		if (nameEnd < 0) {
			return null;
		}
		String id = idsByName.get(reference.substring(0, nameEnd));
		int kindEnd = reference.indexOf(SEPARATOR, nameEnd + 1);
		String kind = reference.substring(nameEnd + 1, kindEnd < 0 ? reference.length() : kindEnd);
		if (id == null || !(kind.equals(BODY) || kind.equals(HEADER))) {
			return null;
		}
		stepIds.add(id);
		String path = kindEnd < 0 ? "" : reference.substring(kindEnd + 1);
		return "{#" + id + SEPARATOR + kind + SEPARATOR + "$" + (path.isEmpty() ? "" : SEPARATOR + path) + "}";
	}

}
