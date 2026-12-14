package io.opencelium.core.invoker.check;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import io.opencelium.common.invoker.InvokerFormat.Attribute;
import io.opencelium.common.invoker.InvokerFormat.Child;
import io.opencelium.common.invoker.InvokerFormat.Element;
import io.opencelium.common.invoker.InvokerFormat.TextKind;
import io.opencelium.common.invoker.InvokerFormat.Uniqueness;
import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.TypedValue;
import io.opencelium.common.invoker.ValueFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.CheckResult;
import io.opencelium.core.invoker.model.ElementPaths;
import io.opencelium.core.invoker.model.XmlCharacters;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The examination of the structure of an invoker file against the description of the format: an unknown or repeated
 * element, an unknown attribute, a missing mandatory element or attribute, a text in an element without a text, a value
 * outside its type, its format, its fixed list or its limits, a character that XML 1.0 cannot hold in a text or in the
 * value of an attribute, and equal names, IDs or statuses on 1 level. The names of the indexed fields of an array are
 * not compared, because the indexes tell them apart. A child element is examined against the description that its
 * parent gives it, so the name of an authentication step is optional and the name of an operation is mandatory. An
 * attribute that can hold a whole number or a text accepts each text.
 * <p>
 * The XML reader refuses a character that XML 1.0 cannot hold, so a file never has one. The element tree of a JSON
 * form has no such reader, and a JSON text can hold the character, for example as the JSON escape of U+0001. The
 * same error {@code invalid-value} names the text or the attribute then, in the order of the tree.
 * <p>
 * The errors are in the order of the file, and the examination stops at {@value CheckResult#MAX_ERRORS} errors. The
 * line of an error is the line of the element that it names, and the line of the parent for a missing element. An
 * unknown element gives 1 error, and its attributes and its content are not examined. No error holds a value of the
 * file, because a value can be a credential.
 * <p>
 * The class is a rule set without state, input or output and without a clock, so the service builds it from the
 * constant description of the format: no test needs to control it.
 */
final class InvokerStructure {

	/** A whole number of digits without a sign and without a leading zero, except for 0; the range is tested apart. */
	private static final Pattern INT32_TEXT = Pattern.compile("0|[1-9][0-9]{0,9}");

	private final InvokerFormat format;

	InvokerStructure(InvokerFormat format) {
		this.format = format;
	}

	/**
	 * @param root the root element of a file that is safe and well-formed XML
	 * @return the errors of the structure, at most {@value CheckResult#MAX_ERRORS}; empty when the structure is correct
	 */
	List<CheckError> examine(XmlElement root) {
		Element description = format.rootElement();
		String path = "/" + root.name();
		if (!root.name().equals(description.name())) {
			return List.of(new CheckError(root.line(), path, CheckErrorCode.UNKNOWN_ELEMENT));
		}
		List<CheckError> errors = new ArrayList<>();
		examine(root, description, path, errors);
		return errors;
	}

	private void examine(XmlElement element, Element description, String path, List<CheckError> errors) {
		examineAttributes(element, description, path, errors);
		examineText(element, description, path, errors);
		examineChildren(element, description, path, errors);
	}

	private void examineAttributes(XmlElement element, Element description, String path, List<CheckError> errors) {
		for (int i = 0; i < element.attributeCount(); i++) {
			String attributePath = ElementPaths.attribute(path, element.attributeName(i));
			Optional<Attribute> known = description.attribute(element.attributeName(i));
			if (known.isEmpty()) {
				add(errors, element.line(), attributePath, CheckErrorCode.UNKNOWN_ATTRIBUTE);
			}
			else if (!XmlCharacters.holdsOnly(element.attributeValue(i))
					|| !isValid(known.get(), element.attributeValue(i), element)) {
				add(errors, element.line(), attributePath, CheckErrorCode.INVALID_VALUE);
			}
		}
		for (Attribute attribute : description.attributes()) {
			if (attribute.mandatory() && element.attribute(attribute.name()) == null) {
				add(errors, element.line(), ElementPaths.attribute(path, attribute.name()),
						CheckErrorCode.MISSING_ATTRIBUTE);
			}
		}
	}

	private void examineText(XmlElement element, Element description, String path, List<CheckError> errors) {
		if (description.text() != TextKind.NONE && !XmlCharacters.holdsOnly(element.text())) {
			add(errors, element.line(), path, CheckErrorCode.INVALID_VALUE);
			return;
		}
		switch (description.text()) {
			case NONE -> {
				if (element.hasText()) {
					add(errors, element.line(), path, CheckErrorCode.UNEXPECTED_TEXT);
				}
			}
			case NAME -> {
				if (!isName(element.text())) {
					add(errors, element.line(), path, CheckErrorCode.INVALID_VALUE);
				}
			}
			case TYPED -> {
				if (element.hasText() && !fitsItsType(element, element.text())) {
					add(errors, element.line(), path, CheckErrorCode.INVALID_VALUE);
				}
			}
			case FREE -> {
			}
		}
	}

	private void examineChildren(XmlElement element, Element description, String path, List<CheckError> errors) {
		Map<String, Integer> counts = new HashMap<>();
		for (XmlElement child : element.children()) {
			counts.merge(child.name(), 1, Integer::sum);
		}
		for (Child child : description.children()) {
			if (counts.getOrDefault(child.element(), 0) < child.min()) {
				add(errors, element.line(), ElementPaths.child(path, child.element(), false, 0),
						CheckErrorCode.MISSING_ELEMENT);
			}
		}
		Map<String, Integer> positions = new HashMap<>();
		Map<String, Set<String>> keys = new HashMap<>();
		for (XmlElement child : element.children()) {
			if (errors.size() >= CheckResult.MAX_ERRORS) {
				return;
			}
			Optional<Child> known = description.child(child.name());
			if (known.isEmpty()) {
				add(errors, child.line(), ElementPaths.child(path, child.name(), false, 0),
						CheckErrorCode.UNKNOWN_ELEMENT);
				continue;
			}
			int position = positions.merge(child.name(), 1, Integer::sum);
			String childPath = ElementPaths.child(path, child.name(), known.get().max() > 1, position);
			if (position > known.get().max()) {
				add(errors, child.line(), childPath, CheckErrorCode.REPEATED_ELEMENT);
			}
			Element childDescription = format.element(description.name(), child.name()).orElseThrow();
			examineKey(child, childDescription, childPath, keys, errors);
			examine(child, childDescription, childPath, errors);
		}
	}

	/**
	 * An element whose key equals the key of an earlier sibling with the same name is a duplicate. An element with an
	 * index is no duplicate, and it is not the earlier sibling of another element, when the description exempts the
	 * elements with an index.
	 */
	private static void examineKey(XmlElement child, Element description, String path, Map<String, Set<String>> keys,
			List<CheckError> errors) {
		Optional<Attribute> key = description.attributes().stream()
			.filter(attribute -> attribute.uniqueness() != Uniqueness.NONE)
			.findFirst();
		if (key.isEmpty() || child.attribute(key.get().name()) == null) {
			return;
		}
		if (key.get().uniqueness() == Uniqueness.EXACT_WITHOUT_INDEX
				&& child.attribute(InvokerFormat.INDEX_ATTRIBUTE) != null) {
			return;
		}
		String value = child.attribute(key.get().name());
		if (key.get().uniqueness() == Uniqueness.IGNORING_CASE) {
			value = value.toLowerCase(Locale.ROOT);
		}
		if (!keys.computeIfAbsent(child.name(), name -> new HashSet<>()).add(value)) {
			add(errors, child.line(), ElementPaths.attribute(path, key.get().name()), CheckErrorCode.DUPLICATE_VALUE);
		}
	}

	private static boolean isValid(Attribute attribute, String value, XmlElement element) {
		return switch (attribute.kind()) {
			case TEXT, INTEGER_OR_TEXT -> true;
			case BOOLEAN -> value.equals("true") || value.equals("false");
			case INTEGER -> attribute.values().isEmpty() ? isInt32(value) : attribute.values().contains(value);
			case CHOICE -> attribute.values().contains(value);
			case FORMAT -> ValueFormat.of(value)
				.filter(valueFormat -> belongsToTypeOf(valueFormat, element))
				.isPresent();
		};
	}

	/**
	 * A whole number of digits, without a sign and without a leading zero, in the range of {@code int32}. The model
	 * builder uses it to tell a whole number from a text in an attribute that can have both.
	 */
	static boolean isInt32(String value) {
		if (!INT32_TEXT.matcher(value).matches()) {
			return false;
		}
		try {
			Integer.parseInt(value);
			return true;
		}
		catch (NumberFormatException ex) {
			return false;
		}
	}

	/**
	 * An element without a type has the type of a text. An element with a type that is not valid has already an error
	 * at its type, so the format is not examined against it.
	 */
	private static boolean belongsToTypeOf(ValueFormat valueFormat, XmlElement element) {
		String typeName = element.attribute(InvokerFormat.TYPE_ATTRIBUTE);
		if (typeName == null) {
			return valueFormat.type() == ValueType.STRING;
		}
		return ValueType.of(typeName).map(type -> type == valueFormat.type()).orElse(true);
	}

	/**
	 * The default value against its type. A format that is not valid, or belongs to another type, has an error at its
	 * attribute, so the value is examined against its type only.
	 */
	private static boolean fitsItsType(XmlElement element, String value) {
		ValueType type = ValueType.of(element.attribute(InvokerFormat.TYPE_ATTRIBUTE)).orElse(null);
		ValueFormat valueFormat = ValueFormat.of(element.attribute(InvokerFormat.FORMAT_ATTRIBUTE))
			.filter(candidate -> belongsToTypeOf(candidate, element))
			.orElse(null);
		try {
			new TypedValue(type, valueFormat, value);
			return true;
		}
		catch (IllegalArgumentException ex) {
			return false;
		}
	}

	/**
	 * A name has {@value InvokerFormat#NAME_MIN_LENGTH} to {@value InvokerFormat#NAME_MAX_LENGTH} characters, and none
	 * is a control character.
	 */
	private static boolean isName(String text) {
		int length = text.codePointCount(0, text.length());
		return length >= InvokerFormat.NAME_MIN_LENGTH && length <= InvokerFormat.NAME_MAX_LENGTH
				&& text.codePoints().noneMatch(Character::isISOControl);
	}

	private static void add(List<CheckError> errors, int line, String path, CheckErrorCode code) {
		if (errors.size() < CheckResult.MAX_ERRORS) {
			errors.add(new CheckError(line, path, code));
		}
	}

}
