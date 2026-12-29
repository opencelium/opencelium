package io.opencelium.core.invoker.legacy;

import java.util.Set;

final class OldPath {

	/** The old elements that can occur more than 1 time: only these get a position, as in the paths of the check. */
	private static final Set<String> REPEATING = Set.of("operation", "field", "item");

	private OldPath() {
	}

	static String child(String parentPath, String childName, int position) {
		return REPEATING.contains(childName) ? parentPath + "/" + childName + "[" + position + "]"
				: parentPath + "/" + childName;
	}

}
