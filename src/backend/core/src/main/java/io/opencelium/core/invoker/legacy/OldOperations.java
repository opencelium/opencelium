package io.opencelium.core.invoker.legacy;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.invoker.model.XmlElement;

/**
 * The operations of an old invoker file with the IDs that they get in the converted invoker, and the operations that
 * become authentication steps.
 * <p>
 * The ID comes from the old name. Each character that an ID does not permit becomes {@code _}: an ID has only ASCII
 * letters, digits, {@code _} and {@code -}. An ID that does not start with an ASCII letter gets {@code op_} before it.
 * The IDs go in the order of the file, across all operations, because an operation and an authentication step share
 * their IDs: an ID in use gets {@code _2}, then {@code _3}, and a long ID is cut to {@value #MAX_ID_LENGTH} characters
 * with its number. The name of an operation is not changed by this class.
 * <p>
 * An old item refers to an operation with <code>%{op.body.x}</code> or <code>%{op.header.x}</code>: the name of the
 * operation, {@code body} or {@code header}, and then a path, up to the closing brace. The name ends at the first dot,
 * as the old format reads it, so an operation whose name has a dot has no reference. The operation that a reference
 * names becomes an authentication step, and its step reference is <code>{#id.body.$.x}</code>. When 2 operations have
 * the same name, the first one is the one that a reference names.
 * <p>
 * A conversion makes 1 object: it holds the IDs, and the steps that its items have named so far.
 */
final class OldOperations {

	private static final int MAX_ID_LENGTH = 100;

	private static final String ID_PREFIX = "op_";

	private static final String OPERATIONS = "operations";

	private static final String OPERATION = "operation";

	private static final String NAME = "name";

	private static final String BODY = "body";

	private static final String HEADER = "header";

	private static final char SEPARATOR = '.';

	/** The ID of each old operation, found by the identity of its element. */
	private final Map<XmlElement, String> ids = new IdentityHashMap<>();

	/** The ID of the first operation with a name. */
	private final Map<String, String> idsByName = new HashMap<>();

	private final Set<String> stepIds = new HashSet<>();

	/** @param root the root element of an old invoker file */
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

	/** @return the ID of an old operation of the file */
	String idOf(XmlElement operation) {
		return ids.get(operation);
	}

	/** @return {@code true} when an item named the operation with the ID, so it is an authentication step */
	boolean isStep(String id) {
		return stepIds.contains(id);
	}

	/**
	 * Reads the text between the braces of <code>%{...}</code> as a reference to an operation. When it is one, the
	 * operation becomes an authentication step.
	 *
	 * @param reference the text between the braces, for example {@code login.body.access_token}
	 * @return the step reference, for example <code>{#login.body.$.access_token}</code>; {@code null} when the text
	 *         names no operation of the file, or names neither the body nor the header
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

	/** @return the ID that the name gives before a number is added, at most {@value #MAX_ID_LENGTH} characters */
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
