package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.invoker.model.XmlElement;

final class OldPagination {

	private static final Set<String> KINDS = Set.of("offset", "page", "cursor", "link");

	private static final Set<String> NUMERIC_KINDS = Set.of("offset", "page");

	private static final String CURSOR = "cursor";

	private static final String LINK = "link";

	private static final String RESULT = "result";

	private static final String SIZE = "size";

	private static final String HAS_MORE = "has_more";

	private static final String LIMIT = "limit";

	private static final String REF = "ref";

	private static final String RESPONSE_PREFIX = "response.";

	private static final String ZERO = "0";

	private final XmlElement element;

	private final String path;

	private final List<XmlElement> kinds = new ArrayList<>();

	private final Map<String, List<XmlElement>> requestPartGroups;

	private final Set<String> itemNames;

	private final Map<String, DefaultValue> values = new HashMap<>();

	private final Map<String, DefaultValue> valuesView = Collections.unmodifiableMap(values);

	private final String next;

	private final String items;

	private final String total;

	private final String more;

	private XmlElement result;

	private XmlElement size;

	private XmlElement hasMore;

	OldPagination(XmlElement element, String path, Set<String> itemNames) {
		this.element = element;
		this.path = path;
		this.itemNames = itemNames;
		Map<String, List<XmlElement>> groups = new LinkedHashMap<>();
		for (XmlElement part : element.children()) {
			switch (part.name()) {
				case RESULT -> result = result == null ? part : result;
				case SIZE -> size = size == null ? part : size;
				case HAS_MORE -> hasMore = hasMore == null ? part : hasMore;
				default -> {
					if (KINDS.contains(part.name())) {
						kinds.add(part);
					}
					else {
						groups.computeIfAbsent(part.name(), name -> new ArrayList<>()).add(part);
					}
					if (!values.containsKey(part.name())) {
						values.put(part.name(), defaultValue(part));
					}
				}
			}
		}
		Map<String, List<XmlElement>> view = new LinkedHashMap<>();
		groups.forEach((name, elements) -> view.put(name, Collections.unmodifiableList(elements)));
		this.requestPartGroups = Collections.unmodifiableMap(view);
		boolean form = hasForm();
		this.items = form ? responsePath(result.attribute(REF)) : null;
		this.next = form && (kind().equals(CURSOR) || kind().equals(LINK))
				? responsePath(kinds.getFirst().attribute(REF)) : null;
		this.total = size == null ? null : responsePath(size.attribute(REF));
		this.more = hasMore == null ? null : responsePath(hasMore.attribute(REF));
	}

	XmlElement element() {
		return element;
	}

	String path() {
		return path;
	}

	boolean hasForm() {
		return kinds.size() == 1 && result != null && result.attribute(REF) != null;
	}

	String kind() {
		return kinds.getFirst().name();
	}

	Map<String, List<XmlElement>> requestPartGroups() {
		return requestPartGroups;
	}

	Map<String, DefaultValue> values() {
		return valuesView;
	}

	String next() {
		return next;
	}

	String items() {
		return items;
	}

	String total() {
		return total;
	}

	String more() {
		return more;
	}

	private DefaultValue defaultValue(XmlElement part) {
		boolean zero = !part.hasText() && (NUMERIC_KINDS.contains(part.name()) || LIMIT.equals(part.name()));
		String text = zero ? ZERO : BraceEscape.escaped(part.text(), itemNames);
		return new DefaultValue(text, SizeLimit.bytesOf(text));
	}

	private static String responsePath(String ref) {
		if (ref == null) {
			return null;
		}
		return ref.startsWith(RESPONSE_PREFIX) ? ref.substring(RESPONSE_PREFIX.length()) : ref;
	}

	/** The bytes are counted 1 time: a text can have millions of characters, and a request many places for it. */
	record DefaultValue(String text, long bytes) {

	}

}
