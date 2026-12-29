package io.opencelium.core.invoker.legacy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.XmlElement;

final class HeaderConversion {

	private static final String ITEM = "item";

	private static final String NAME = "name";

	private static final String CONTENT_TYPE = "Content-Type";

	private static final String HEADERS = "headers";

	private static final String HEADER = "header";

	private final Set<String> itemNames;

	HeaderConversion(Set<String> itemNames) {
		this.itemNames = itemNames;
	}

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

	record Headers(XmlElement element, String mediaType, List<ContentTypeItem> contentTypeItems) {

		static final Headers NONE = new Headers(null, null, List.of());

		Headers {
			contentTypeItems = List.copyOf(contentTypeItems);
		}

	}

	record ContentTypeItem(XmlElement item, int position) {

		String path(String headerPath) {
			return OldPath.child(headerPath, ITEM, position);
		}

	}

}
