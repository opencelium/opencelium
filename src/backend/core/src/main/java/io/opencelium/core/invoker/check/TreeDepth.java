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

final class TreeDepth {

	private final InvokerFormat format;

	TreeDepth(InvokerFormat format) {
		this.format = format;
	}

	Optional<CheckError> examine(XmlElement root) {
		List<XmlElement> chain = new ArrayList<>();
		if (!findFirstTooDeep(root, 1, chain)) {
			return Optional.empty();
		}
		return Optional.of(new CheckError(chain.getLast().line(), path(chain), CheckErrorCode.TOO_DEEP));
	}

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
