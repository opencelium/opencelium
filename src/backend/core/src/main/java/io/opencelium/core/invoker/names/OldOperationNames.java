package io.opencelium.core.invoker.names;

/// The names of the operations in the files of OpenCelium 5. An old invoker file and an old template file must give
/// the same ID for 1 name: else a node names no operation of its invoker.
public final class OldOperationNames {

	public static final int MAX_ID_LENGTH = 100;

	private static final String ID_PREFIX = "op_";

	private OldOperationNames() {
	}

	/// 2 names can give the same ID. The caller that knows all names adds a number.
	public static String idOf(String name) {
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
