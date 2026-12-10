package io.opencelium.core.invoker.legacy;

import java.util.Set;

/**
 * The element path of a part of an old invoker file, in the XPath form of the check. The old format has no description
 * for the path writer of the check, so this class has a small list of the old elements that can occur more than 1 time
 * in their parent. Only an element of the list gets a position, from 1 among the child elements with its name, as the
 * check gives a position to a child element that the format permits more than 1 time. So the path of an old part has
 * the same form in each file, and it does not depend on the other elements of its file.
 */
final class OldPath {

	/** The old elements that occur more than 1 time in their parent. */
	private static final Set<String> REPEATING = Set.of("operation", "field", "item");

	private OldPath() {
	}

	/**
	 * @param parentPath the path of the parent element
	 * @param childName  the name of the child element
	 * @param position   the position of the child among the child elements with its name, from 1
	 * @return the path of the child element
	 */
	static String child(String parentPath, String childName, int position) {
		return REPEATING.contains(childName) ? parentPath + "/" + childName + "[" + position + "]"
				: parentPath + "/" + childName;
	}

}
