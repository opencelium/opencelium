package io.opencelium.core.invoker.legacy;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.XmlElement;

/**
 * The conversion of the items of an old invoker file: {@code requiredData} becomes {@code config}, and each
 * {@code item} keeps its name, its text and its place. Its attribute {@code visibility} becomes {@code access} with the
 * same value, and its attribute {@code type} goes away. Another attribute and another child element stay as they are.
 * <p>
 * The text of a private item can have <code>{a:b}</code>: 2 item names with a colon between them, in braces, for a
 * header that carries a name and a password. The converter adds the computed item {@code <name>Basic} with
 * {@code encode="base64"} and the text <code>{a}:{b}</code> directly before the old item, and the text of the old item
 * has <code>{&lt;name&gt;Basic}</code> in place of <code>{a:b}</code>. The converter makes the pair from the text only:
 * it does not look for the items {@code a} and {@code b}, because the check of the converted invoker does it. A name
 * that no other item has gets the new item as it is. Else it gets {@code _} and the lowest number from 2 that no item
 * has, so the name of an item of the old file, also of an item that comes later in the file, never changes.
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

	/**
	 * <code>{a:b}</code>: the name {@code a} has no colon, because the first colon ends it. Both names follow the rule of
	 * an item name for the characters: no brace and no white space.
	 */
	private static final Pattern BASIC_PAIR = Pattern.compile("\\{([^{}:\\s]+):([^{}\\s]+)}");

	private final XmlElement requiredData;

	private final SizeLimit limit;

	private final Set<String> namesInUse = new HashSet<>();

	/** The last number that {@link #newName} gave to a base name: each number from 2 to it is in use. */
	private final Map<String, Integer> lastNumbers = new HashMap<>();

	/**
	 * @param requiredData the element {@code requiredData} of an old invoker file
	 * @param limit        the count of the bytes that the conversion adds to the XML form
	 */
	ItemConversion(XmlElement requiredData, SizeLimit limit) {
		this.requiredData = requiredData;
		this.limit = limit;
		for (XmlElement child : requiredData.children(ITEM)) {
			String name = child.attribute(NAME);
			if (name != null) {
				namesInUse.add(name);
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
			Matcher pair = BASIC_PAIR.matcher(text);
			StringBuilder converted = new StringBuilder();
			while (pair.find()) {
				String basicName = newName(name + BASIC_SUFFIX);
				String basicText = "{" + pair.group(1) + "}:{" + pair.group(2) + "}";
				String placeholder = "{" + basicName + "}";
				if (!limit.add(utf8Length(basicName) + utf8Length(basicText) + utf8Length(placeholder))) {
					return;
				}
				config.child(basicItem(old, basicName, basicText));
				pair.appendReplacement(converted, Matcher.quoteReplacement(placeholder));
			}
			pair.appendTail(converted);
			text = converted.toString();
		}
		config.child(item(old, text));
	}

	/** @return the computed item with the name and the text, with the line of the old item */
	private static XmlElement basicItem(XmlElement old, String name, String text) {
		return new ElementBuilder(ITEM, old.line()).attribute(NAME, name)
			.attribute(ACCESS, PRIVATE)
			.attribute(ENCODE, BASE64)
			.text(text)
			.build();
	}

	private static long utf8Length(String text) {
		return text.getBytes(StandardCharsets.UTF_8).length;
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

	/**
	 * The names in use only grow. So when a call gave the number N to a base name, each number from 2 to N is in use,
	 * and the next search for this base starts at N + 1: the result is still the lowest number that no item has, and a
	 * text with many pairs does not search from 2 again for each pair.
	 *
	 * @return the base, or else the base with {@code _} and the lowest number from 2 that no item has; the name is in use
	 *         from now on
	 */
	private String newName(String base) {
		if (namesInUse.add(base)) {
			return base;
		}
		int number = lastNumbers.getOrDefault(base, 1) + 1;
		String name = base + "_" + number;
		while (!namesInUse.add(name)) {
			number++;
			name = base + "_" + number;
		}
		lastNumbers.put(base, number);
		return name;
	}

}
