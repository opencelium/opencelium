package io.opencelium.core.invoker.legacy;

import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.core.invoker.model.XmlElement;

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

	private static final Pattern REFERENCE_OR_PAIR = Pattern.compile("%\\{([^{}]+)}|\\{([^{}:\\s]+):([^{}\\s]+)}");

	private final XmlElement requiredData;

	private final SizeLimit limit;

	private final OldOperations operations;

	private final FreeNames names = new FreeNames(Integer.MAX_VALUE);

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
					// This text names no operation, but the next search can still find a pair {a:b} in the same braces.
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

	private String addStep(ElementBuilder config, XmlElement old, String base, String reference) {
		String name = names.claim(base);
		String placeholder = "{" + name + "}";
		if (!limit.add(SizeLimit.bytesOf(name) + SizeLimit.bytesOf(reference) + SizeLimit.bytesOf(placeholder))) {
			return null;
		}
		config.child(addedItem(old, name, reference, null));
		return placeholder;
	}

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

	private static String convertedAttribute(String attribute) {
		return switch (attribute) {
			case InvokerFormat.TYPE_ATTRIBUTE -> null;
			case VISIBILITY -> ACCESS;
			default -> attribute;
		};
	}

}
