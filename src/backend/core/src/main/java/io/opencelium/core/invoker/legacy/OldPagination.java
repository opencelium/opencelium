package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.core.invoker.model.XmlElement;

/**
 * An old element {@code pagination}, read for the conversion. Its child elements have 3 roles:
 * <ul>
 * <li>An element {@code offset}, {@code page}, {@code cursor} or {@code link} gives the paging kind. A pagination has
 * a form in the invoker format only with exactly 1 of them.</li>
 * <li>The elements {@code result}, {@code size} and {@code has_more} give the paths in the response of a page with
 * their attribute {@code ref}. A pagination has a form only when its first {@code result} has a {@code ref}, because
 * the page array is necessary for each paging kind. The first element with a name gives the path.</li>
 * <li>Each other element is a part of the request: its name is a placeholder <code>@{name}</code> in the request of the
 * operation, and its text is the default value of the place of that placeholder.</li>
 * </ul>
 * The text of an element is the default value at the place of its placeholder, with the brace rule of every default
 * value: each opening brace that starts no placeholder of an item becomes <code>\{</code>. An empty {@code offset},
 * {@code page} and {@code limit} give 0, which is a start value and a page size that a request can send, and another
 * empty element gives no default value. The path of the response loses the prefix {@code response.} of the old format, so
 * {@code response.body.$.items} becomes {@code body.$.items}, and a path without the prefix stays as it is, so that
 * the check names it.
 * <p>
 * The class holds no state that changes after the constructor, so 1 old pagination of the root element serves all
 * operations that use it.
 */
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

	/**
	 * @param element   the old element {@code pagination}
	 * @param path      the element path of the old element, in the XPath form
	 * @param itemNames the names of the items of the old file; a set that nobody changes
	 */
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

	/** @return the old element {@code pagination} */
	XmlElement element() {
		return element;
	}

	/** @return the element path of the old element */
	String path() {
		return path;
	}

	/**
	 * @return {@code true} when the old pagination can be a pagination of the invoker format: it has exactly 1 element of
	 *         a paging kind and a {@code result} with a {@code ref}. The rules of the check decide the other rules of
	 *         the pagination.
	 */
	boolean hasForm() {
		return kinds.size() == 1 && result != null && result.attribute(REF) != null;
	}

	/** @return the name of the element of the paging kind, which is the paging kind; for a pagination with a form */
	String kind() {
		return kinds.getFirst().name();
	}

	/**
	 * @return the child elements that are no element of a paging kind and no element with a path of the response: each
	 *         is a part of the request. They are grouped by name, in the order of the first element of each name, and the
	 *         elements of 1 name are in the order of the file. A request has a place for a name, so a caller decides a
	 *         name once and not an element of the name once, and an old pagination with many elements of 1 name costs 1
	 *         step for each operation. The map and its lists are views that nobody can change.
	 */
	Map<String, List<XmlElement>> requestPartGroups() {
		return requestPartGroups;
	}

	/**
	 * @return the default value that the place of the placeholder <code>@{name}</code> gets, for the name of each element
	 *         that is no element with a path of the response; the first element with a name gives the value. The map is a
	 *         view that nobody can change, because 1 old pagination of the root element serves all operations.
	 */
	Map<String, DefaultValue> values() {
		return valuesView;
	}

	/**
	 * @return the path of the next cursor or the next URL: the {@code ref} of {@code cursor} or {@code link}; {@code null}
	 *         for another paging kind and for an element without a {@code ref}, and for a pagination without a form
	 */
	String next() {
		return next;
	}

	/** @return the path of the page array: the {@code ref} of {@code result}; {@code null} without a form */
	String items() {
		return items;
	}

	/** @return the path of the size of the full list: the {@code ref} of {@code size}; {@code null} when there is none */
	String total() {
		return total;
	}

	/** @return the path of the flag of more pages: the {@code ref} of {@code has_more}; {@code null} when there is none */
	String more() {
		return more;
	}

	private DefaultValue defaultValue(XmlElement part) {
		boolean zero = !part.hasText() && (NUMERIC_KINDS.contains(part.name()) || LIMIT.equals(part.name()));
		String text = zero ? ZERO : BraceEscape.escaped(part.text(), itemNames);
		return new DefaultValue(text, SizeLimit.bytesOf(text));
	}

	/** @return the path without the prefix of the old format; {@code null} for no {@code ref} */
	private static String responsePath(String ref) {
		if (ref == null) {
			return null;
		}
		return ref.startsWith(RESPONSE_PREFIX) ? ref.substring(RESPONSE_PREFIX.length()) : ref;
	}

	/**
	 * The default value that a place gets, with its bytes in UTF-8, which the class computes once, because a text can
	 * have millions of characters and a request can have many places for it.
	 *
	 * @param text  the default value, with the brace rule applied
	 * @param bytes the number of bytes of the text in UTF-8
	 */
	record DefaultValue(String text, long bytes) {

	}

}
