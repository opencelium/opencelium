package io.opencelium.core.invoker.model;

import java.util.List;

import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;
import io.opencelium.common.invoker.InvokerFormat;

/**
 * The element paths of the check result, in the XPath form. The structure check and the rule sets write each path with
 * the same methods, so a path has 1 form: a position from 1 marks a child element that the format permits more than 1
 * time at its place, and {@code @name} marks an attribute.
 */
public final class ElementPaths {

	private ElementPaths() {
	}

	/** @return the path of the attribute of the element with the path */
	public static String attribute(String elementPath, String attributeName) {
		return elementPath + "/@" + attributeName;
	}

	/**
	 * @param parentPath the path of the parent element
	 * @param childName  the name of the child element
	 * @param repeats    {@code true} when the format permits more than 1 child element with this name in the parent
	 * @param position   the position of the child among the child elements with its name, from 1; used only when the
	 *                   child element repeats
	 * @return the path of the child element
	 */
	public static String child(String parentPath, String childName, boolean repeats, int position) {
		return repeats ? parentPath + "/" + childName + "[" + position + "]" : parentPath + "/" + childName;
	}

	/**
	 * The path of 1 element of a tree whose structure is correct. The search goes from the root to the element and at
	 * each level it takes the child element that holds the element: the last child that starts at or before the element
	 * in the file, found by a binary search on the order of the start tags. So it visits only the elements on the way,
	 * and it writes the paths of those elements only. The cost is the depth of the element, and for each level the
	 * logarithm of the number of children and a count of the earlier children with the same name. The description of
	 * each child is the one that its parent gives it, for example the operation in the element {@code authentication}.
	 *
	 * @param format the description of the format of the file
	 * @param root   the root element of the tree
	 * @param target an element of the tree
	 * @return the path of the target element
	 */
	public static String of(InvokerFormat format, XmlElement root, XmlElement target) {
		String path = "/" + root.name();
		Element description = format.rootElement();
		XmlElement element = root;
		while (element != target) {
			List<XmlElement> children = element.children();
			int index = lastStartingAtOrBefore(children, target.order());
			if (index < 0) {
				throw new IllegalArgumentException("The element is not in the tree.");
			}
			XmlElement child = children.get(index);
			Child permitted = description.child(child.name()).orElseThrow();
			path = child(path, child.name(), permitted.max() > 1, positionAmongSameName(children, index));
			description = format.element(description.name(), child.name()).orElseThrow();
			element = child;
		}
		return path;
	}

	/** @return the index of the last child whose order is at most the given order; -1 when there is none */
	private static int lastStartingAtOrBefore(List<XmlElement> children, int order) {
		int low = 0;
		int high = children.size() - 1;
		int found = -1;
		while (low <= high) {
			int middle = (low + high) >>> 1;
			if (children.get(middle).order() <= order) {
				found = middle;
				low = middle + 1;
			}
			else {
				high = middle - 1;
			}
		}
		return found;
	}

	/** @return the position, from 1, of the child at the index among the children with the same name */
	private static int positionAmongSameName(List<XmlElement> children, int index) {
		String name = children.get(index).name();
		int position = 0;
		for (int i = 0; i <= index; i++) {
			if (children.get(i).name().equals(name)) {
				position++;
			}
		}
		return position;
	}

}
