package io.opencelium.core.invoker.check;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;
import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.ElementPaths;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The depth limit of an element tree that the XML reader did not read: the tree of a converted invoker, and the tree of
 * a JSON form. The XML reader stops at an element deeper than {@value InvokerFileParser#MAX_DEPTH} levels, but the
 * conversion makes a tree that is deeper than its old file: an old array gets the element {@code items} 1 level below
 * it. A JSON form has no reader that counts levels. So the check applies the limit of the reader to such a tree, before
 * the examination of its structure.
 * <p>
 * The error is the error of the reader: the first element that is deeper than the limit in the order of the tree, with
 * its line, and its element path. The tree has not been examined, so it can have an element that the format does not
 * know. The path of such an element, and of each element below it, has no position, as the structure check writes the
 * path of an unknown element. The class is a rule without state, input or output, and it keeps no text of the tree.
 */
final class TreeDepth {

	private final InvokerFormat format;

	TreeDepth(InvokerFormat format) {
		this.format = format;
	}

	/**
	 * @param root the root element of a tree that the XML reader did not read
	 * @return the error of the first element deeper than the limit, with the root element at the level 1; empty when no
	 *         element is that deep
	 */
	Optional<CheckError> examine(XmlElement root) {
		List<XmlElement> chain = new ArrayList<>();
		if (!findFirstTooDeep(root, 1, chain)) {
			return Optional.empty();
		}
		return Optional.of(new CheckError(chain.getLast().line(), path(chain), CheckErrorCode.TOO_DEEP));
	}

	/**
	 * Goes through the tree in document order and stops at the first element below the limit. The recursion has the depth
	 * of the limit at most, because it stops at that element.
	 *
	 * @param chain the elements from the root to the element that is visited; at the end, the chain to the first element
	 *              that is too deep
	 * @return {@code true} when an element of the tree is too deep
	 */
	private static boolean findFirstTooDeep(XmlElement element, int level, List<XmlElement> chain) {
		chain.add(element);
		if (level > InvokerFileParser.MAX_DEPTH) {
			return true;
		}
		for (XmlElement child : element.children()) {
			if (findFirstTooDeep(child, level + 1, chain)) {
				return true;
			}
		}
		chain.removeLast();
		return false;
	}

	/** @return the element path of the last element of the chain, which starts with the root element */
	private String path(List<XmlElement> chain) {
		String path = "/" + chain.getFirst().name();
		Element description = format.rootElement();
		for (int i = 1; i < chain.size(); i++) {
			XmlElement parent = chain.get(i - 1);
			XmlElement element = chain.get(i);
			Optional<Child> known = description == null ? Optional.empty() : description.child(element.name());
			boolean repeats = known.map(child -> child.max() > 1).orElse(false);
			path = ElementPaths.child(path, element.name(), repeats, position(parent, element));
			description = known.isPresent() ? format.element(description.name(), element.name()).orElse(null) : null;
		}
		return path;
	}

	/** @return the position, from 1, of the child among the child elements of the parent with its name */
	private static int position(XmlElement parent, XmlElement child) {
		int position = 0;
		for (XmlElement sibling : parent.children()) {
			if (sibling.name().equals(child.name())) {
				position++;
			}
			if (sibling == child) {
				return position;
			}
		}
		throw new IllegalArgumentException("The element is not a child of the parent.");
	}

}
