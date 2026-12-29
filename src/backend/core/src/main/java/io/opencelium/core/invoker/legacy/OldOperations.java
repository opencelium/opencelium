package io.opencelium.core.invoker.legacy;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.invoker.model.XmlElement;

final class OldOperations {

	private static final int MAX_ID_LENGTH = 100;

	private static final String ID_PREFIX = "op_";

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
		FreeNames freeIds = new FreeNames(MAX_ID_LENGTH);
		for (XmlElement operations : root.children(OPERATIONS)) {
			for (XmlElement operation : operations.children(OPERATION)) {
				String name = operation.attribute(NAME);
				String id = freeIds.claim(baseId(name == null ? "" : name));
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

	private static String baseId(String name) {
		StringBuilder id = new StringBuilder(name.length() + ID_PREFIX.length());
		name.codePoints().forEach(character -> id.append(isIdCharacter(character) ? (char) character : '_'));
		if (id.isEmpty() || !isAsciiLetter(id.charAt(0))) {
			id.insert(0, ID_PREFIX);
		}
		id.setLength(Math.min(id.length(), MAX_ID_LENGTH));
		return id.toString();
	}

	private static boolean isIdCharacter(int character) {
		return isAsciiLetter(character) || character >= '0' && character <= '9' || character == '_' || character == '-';
	}

	private static boolean isAsciiLetter(int character) {
		return character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z';
	}

}
