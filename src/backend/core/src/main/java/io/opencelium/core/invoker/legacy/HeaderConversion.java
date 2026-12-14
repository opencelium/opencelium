package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The conversion of the old element {@code header} of a request or of a response. Each {@code item} becomes a
 * {@code header} of the element {@code headers}, in the order of the file, with its name, its text and its other
 * attributes; the attribute {@code type} of the item goes away. Each opening brace in the text that starts no placeholder
 * of an item becomes <code>\{</code>. Another child element stays as it is.
 * <p>
 * The item {@code Content-Type}, with its name in any case, is no header of the converted part, because the media type of
 * the body is the media type of the part. The first such item with a text gives that media type, without the space at its
 * start and at its end, and the caller finds each such item in the result, because a request without a body gives a
 * warning for it. An old {@code header} that has no child element left gives no {@code headers}.
 * <p>
 * A conversion makes 1 object: it holds the names of the items of its file.
 */
final class HeaderConversion {

	private static final String ITEM = "item";

	private static final String NAME = "name";

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String HEADERS = "headers";

	private static final String HEADER = "header";

	private final Set<String> itemNames;

	/** @param itemNames the names of the items of the old file; a set that nobody changes */
	HeaderConversion(Set<String> itemNames) {
		this.itemNames = itemNames;
	}

	/**
	 * @param old the old element {@code header}
	 * @return the converted headers, the media type of the item {@code Content-Type}, and that item
	 */
	Headers convert(XmlElement old) {
		ElementBuilder headers = new ElementBuilder(HEADERS, old.line()).attributesOf(old, UnaryOperator.identity())
			.text(old.text());
		List<ContentTypeItem> contentTypeItems = new ArrayList<>();
		String mediaType = null;
		boolean empty = true;
		int position = 0;
		for (XmlElement part : old.children()) {
			if (!part.name().equals(ITEM)) {
				headers.child(part);
				empty = false;
				continue;
			}
			position++;
			if (CONTENT_TYPE.equalsIgnoreCase(part.attribute(NAME))) {
				contentTypeItems.add(new ContentTypeItem(part, position));
				mediaType = mediaType == null && part.hasText() ? part.text().strip() : mediaType;
				continue;
			}
			headers.child(header(part));
			empty = false;
		}
		return new Headers(empty ? null : headers.build(), mediaType, contentTypeItems);
	}

	private XmlElement header(XmlElement item) {
		return new ElementBuilder(HEADER, item.line())
			.attributesOf(item, attribute -> attribute.equals(InvokerFormat.TYPE_ATTRIBUTE) ? null : attribute)
			.text(BraceEscape.escaped(item.text(), itemNames))
			.children(item.children())
			.build();
	}

	/**
	 * The converted headers of 1 old element {@code header}.
	 *
	 * @param element          the element {@code headers}; {@code null} when no header is left
	 * @param mediaType        the text of the first item {@code Content-Type} with a text; {@code null} when there is none
	 * @param contentTypeItems each item {@code Content-Type}, in the order of the file
	 */
	record Headers(XmlElement element, String mediaType, List<ContentTypeItem> contentTypeItems) {

		/** The result for a part without an element {@code header}. */
		static final Headers NONE = new Headers(null, null, List.of());

		Headers {
			contentTypeItems = List.copyOf(contentTypeItems);
		}

	}

	/**
	 * An old item {@code Content-Type}. It keeps its position and no path, because a request with many such items would
	 * keep many paths, and only the first warnings of a file are kept.
	 *
	 * @param item     the old item
	 * @param position the position of the item among the child elements {@code item} of the old {@code header}, from 1
	 */
	record ContentTypeItem(XmlElement item, int position) {

		/**
		 * @param headerPath the element path of the old element {@code header}, in the XPath form
		 * @return the element path of the old item
		 */
		String path(String headerPath) {
			return OldPath.child(headerPath, ITEM, position);
		}

	}

}
