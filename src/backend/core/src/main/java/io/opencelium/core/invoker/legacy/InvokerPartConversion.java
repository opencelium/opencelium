package io.opencelium.core.invoker.legacy;

import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.WarningCode;
import io.opencelium.core.invoker.XmlElement;

/**
 * The conversion of the root element of an old invoker file: the invoker parts. The root element gets the attribute
 * {@code formatVersion} and loses the attribute {@code type}. {@code category_tags} becomes {@code tags}, with a
 * {@code tag} for each of its {@code item} children. {@code requiredData} becomes {@code config}, and
 * {@link ItemConversion} converts its items. {@code icon} goes away with a warning, and {@code authType} goes away
 * without one. Each other child of the root element, for example the name, the description, the hint and the
 * operations, stays as it is.
 * <p>
 * The child elements go in the order of the old file, so the warnings go in that order too. The conversion stops at the
 * first child element after the count of the size limit passed the limit. A conversion makes 1 object: it holds the
 * warnings and the count of its file.
 */
final class InvokerPartConversion {

	private static final String FORMAT_VERSION = "1";

	private static final String ICON = "icon";

	private static final String AUTH_TYPE = "authType";

	private static final String CATEGORY_TAGS = "category_tags";

	private static final String REQUIRED_DATA = "requiredData";

	private static final String ITEM = "item";

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	/**
	 * @param warnings the collector of the warnings of the file
	 * @param limit    the count of the bytes that the conversion adds to the XML form; the conversion stops when it passes
	 *                 the limit
	 */
	InvokerPartConversion(ConversionWarnings warnings, SizeLimit limit) {
		this.warnings = warnings;
		this.limit = limit;
	}

	/**
	 * @param root the root element of an old invoker file
	 * @return the root element of the converted invoker; an incomplete tree when the count of the size limit passed the
	 *         limit, which the caller does not use
	 */
	XmlElement convert(XmlElement root) {
		String rootPath = "/" + root.name();
		ElementBuilder invoker = new ElementBuilder(root.name(), root.line())
			.attribute(InvokerFormat.VERSION_ATTRIBUTE, FORMAT_VERSION)
			.attributesOf(root, attribute -> attribute.equals(InvokerFormat.TYPE_ATTRIBUTE) ? null : attribute)
			.text(root.text());
		for (XmlElement part : root.children()) {
			if (limit.passed()) {
				break;
			}
			switch (part.name()) {
				case ICON -> warnings.add(part, rootPath + "/" + ICON, WarningCode.ICON_REMOVED);
				case AUTH_TYPE -> {
				}
				case CATEGORY_TAGS -> invoker.child(tags(part));
				case REQUIRED_DATA -> invoker.child(new ItemConversion(part, limit).convert());
				default -> invoker.child(part);
			}
		}
		return invoker.build();
	}

	/** The element {@code tags} with a {@code tag} for each {@code item}; another child element stays as it is. */
	private static XmlElement tags(XmlElement categoryTags) {
		ElementBuilder tags = new ElementBuilder("tags", categoryTags.line())
			.attributesOf(categoryTags, UnaryOperator.identity())
			.text(categoryTags.text());
		for (XmlElement part : categoryTags.children()) {
			tags.child(part.name().equals(ITEM) ? tag(part) : part);
		}
		return tags.build();
	}

	private static XmlElement tag(XmlElement item) {
		return new ElementBuilder("tag", item.line()).attributesOf(item, UnaryOperator.identity())
			.text(item.text())
			.children(item.children())
			.build();
	}

}
