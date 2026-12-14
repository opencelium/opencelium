package io.opencelium.core.invoker.legacy;

import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The conversion of the items of an old invoker file: {@code requiredData} becomes {@code config}, and each
 * {@code item} keeps its name, its text and its place. Its attribute {@code visibility} becomes {@code access} with the
 * same value, and its attribute {@code type} goes away. Another attribute and another child element stay as they are.
 * <p>
 * The text of a private item can have <code>{a:b}</code>: 2 item names with a colon between them, in braces, for a
 * header that carries a name and a password. The converter adds the computed item {@code <name>Basic} with
 * {@code encode="base64"} and the text <code>{a}:{b}</code> directly before the old item, and the text of the old item
 * has <code>{&lt;name&gt;Basic}</code> in place of <code>{a:b}</code>. The converter makes the pair from the text only:
 * it does not look for the items {@code a} and {@code b}, because the check of the converted invoker does it.
 * <p>
 * The text of a private item can also have a reference to the response of an operation, <code>%{op.body.x}</code> or
 * <code>%{op.header.x}</code>, which {@link OldOperations} turns into a step reference. When the whole text is 1
 * reference, the old item keeps it as its text, and it is a step item. Else the text has other text, or more than 1
 * reference. Then the converter adds the step item {@code <name>Step} with the step reference as its text, directly
 * before the old item, for each reference, and the text of the old item has <code>{&lt;name&gt;Step}</code> in place of
 * the reference, so that the old item is a computed item. A text that looks like a reference but names no operation of
 * the file stays as it is. A <code>{a:b}</code> inside such a text is a pair, as for any other text.
 * <p>
 * A name that no other item has gets the new item as it is. Else it gets {@code _} and the lowest number from 2 that no
 * item has, so the name of an item of the old file, also of an item that comes later in the file, never changes. Each
 * new item counts against the size limit of the conversion with the bytes of its name, its text and the placeholder
 * that replaces its part of the old text, which the XML form holds each. The conversion stops at the first item after
 * the count passed the limit.
 * <p>
 * A conversion makes 1 object: it holds the names that the items of its {@code requiredData} use.
 */
final class ItemConversion {

	private static final String ITEM = "item";

	private static final String NAME = "name";

	private static final String VISIBILITY = "visibility";

	private static final String ACCESS = "access";

	private static final String PRIVATE = "private";

	private static final String ENCODE = "encode";

	private static final String BASE64 = "base64";

	private static final String BASIC_SUFFIX = "Basic";

	private static final String STEP_SUFFIX = "Step";

	/**
	 * Either <code>%{reference}</code> (the group 1 is the text between the braces) or <code>{a:b}</code> (the groups 2
	 * and 3 are {@code a} and {@code b}): the name {@code a} has no colon, because the first colon ends it. Both names
	 * follow the rule of an item name for the characters: no brace and no white space. A reference starts 1 character
	 * before the brace of a pair, so the converter reads a <code>%{a:b}</code> that names no operation as a pair, by the
	 * next search from the brace.
	 */
	private static final Pattern REFERENCE_OR_PAIR = Pattern.compile("%\\{([^{}]+)}|\\{([^{}:\\s]+):([^{}\\s]+)}");

	private final XmlElement requiredData;

	private final SizeLimit limit;

	private final OldOperations operations;

	private final FreeNames names = new FreeNames(Integer.MAX_VALUE);

	/**
	 * @param requiredData the element {@code requiredData} of an old invoker file
	 * @param limit        the count of the bytes that the conversion adds to the XML form
	 * @param operations   the operations of the old file, which a reference in a text names
	 */
	ItemConversion(XmlElement requiredData, SizeLimit limit, OldOperations operations) {
		this.requiredData = requiredData;
		this.limit = limit;
		this.operations = operations;
		for (XmlElement child : requiredData.children(ITEM)) {
			String name = child.attribute(NAME);
			if (name != null) {
				names.reserve(name);
			}
		}
	}

	/** @return the element {@code config} of the converted invoker; incomplete when the count passed the size limit */
	XmlElement convert() {
		ElementBuilder config = new ElementBuilder("config", requiredData.line())
			.attributesOf(requiredData, UnaryOperator.identity())
			.text(requiredData.text());
		for (XmlElement part : requiredData.children()) {
			if (limit.passed()) {
				break;
			}
			if (part.name().equals(ITEM)) {
				addItem(config, part);
			}
			else {
				config.child(part);
			}
		}
		return config.build();
	}

	private void addItem(ElementBuilder config, XmlElement old) {
		String text = old.text();
		String name = old.attribute(NAME);
		if (name != null && PRIVATE.equals(old.attribute(VISIBILITY))) {
			Matcher match = REFERENCE_OR_PAIR.matcher(text);
			StringBuilder converted = new StringBuilder();
			int copied = 0;
			int from = 0;
			while (match.find(from)) {
				String reference = match.group(1) == null ? null : operations.stepReference(match.group(1));
				if (match.group(1) != null && reference == null) {
					from = match.start() + 1;
					continue;
				}
				if (reference != null && match.start() == 0 && match.end() == text.length()) {
					converted.append(reference);
					copied = match.end();
					break;
				}
				String placeholder = reference == null
						? addPair(config, old, name + BASIC_SUFFIX, match.group(2), match.group(3))
						: addStep(config, old, name + STEP_SUFFIX, reference);
				if (placeholder == null) {
					return;
				}
				converted.append(text, copied, match.start()).append(placeholder);
				copied = match.end();
				from = match.end();
			}
			converted.append(text, copied, text.length());
			text = converted.toString();
		}
		config.child(item(old, text));
	}

	/**
	 * Adds the computed item for a pair <code>{a:b}</code>.
	 *
	 * @return the placeholder of the new item; {@code null} when the count passed the size limit
	 */
	private String addPair(ElementBuilder config, XmlElement old, String base, String first, String second) {
		String name = names.claim(base);
		String text = "{" + first + "}:{" + second + "}";
		String placeholder = "{" + name + "}";
		if (!limit.add(SizeLimit.bytesOf(name) + SizeLimit.bytesOf(text) + SizeLimit.bytesOf(placeholder))) {
			return null;
		}
		config.child(addedItem(old, name, text, BASE64));
		return placeholder;
	}

	/**
	 * Adds the step item for a step reference in a text with more text than that reference.
	 *
	 * @return the placeholder of the new item; {@code null} when the count passed the size limit
	 */
	private String addStep(ElementBuilder config, XmlElement old, String base, String reference) {
		String name = names.claim(base);
		String placeholder = "{" + name + "}";
		if (!limit.add(SizeLimit.bytesOf(name) + SizeLimit.bytesOf(reference) + SizeLimit.bytesOf(placeholder))) {
			return null;
		}
		config.child(addedItem(old, name, reference, null));
		return placeholder;
	}

	/**
	 * @param encode the value of the attribute {@code encode}; {@code null} for an item without it
	 * @return the private item with the name and the text, with the line of the old item
	 */
	private static XmlElement addedItem(XmlElement old, String name, String text, String encode) {
		ElementBuilder item = new ElementBuilder(ITEM, old.line()).attribute(NAME, name).attribute(ACCESS, PRIVATE);
		if (encode != null) {
			item.attribute(ENCODE, encode);
		}
		return item.text(text).build();
	}

	private static XmlElement item(XmlElement old, String text) {
		return new ElementBuilder(ITEM, old.line()).attributesOf(old, ItemConversion::convertedAttribute)
			.text(text)
			.children(old.children())
			.build();
	}

	/** @return the name of an attribute in the converted item; {@code null} drops the attribute */
	private static String convertedAttribute(String attribute) {
		return switch (attribute) {
			case InvokerFormat.TYPE_ATTRIBUTE -> null;
			case VISIBILITY -> ACCESS;
			default -> attribute;
		};
	}

}
