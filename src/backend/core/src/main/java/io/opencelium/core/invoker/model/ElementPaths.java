package io.opencelium.core.invoker.model;

import java.util.List;

import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;
import io.opencelium.common.invoker.InvokerFormat;

public final class ElementPaths {

	private ElementPaths() {
	}

	public static String attribute(String elementPath, String attributeName) {
		return elementPath + "/@" + attributeName;
	}

	public static String child(String parentPath, String childName, boolean repeats, int position) {
		return repeats ? parentPath + "/" + childName + "[" + position + "]" : parentPath + "/" + childName;
	}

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
