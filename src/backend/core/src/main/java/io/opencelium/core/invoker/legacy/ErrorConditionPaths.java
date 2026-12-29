package io.opencelium.core.invoker.legacy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.XmlElement;

final class ErrorConditionPaths {

	private static final String FIELD = "field";

	private static final String NAME = "name";

	private static final String ROOT = "body.$";

	private static final int ROOT_BYTES = ROOT.length();

	private static final String ATTRIBUTES_FIELD = "__oc__attributes";

	private static final String VALUE_FIELD = "__oc__value";

	private static final String ARRAY = ValueType.ARRAY.typeName();

	private static final String OBJECT = ValueType.OBJECT.typeName();

	/** The bytes of {@code <errorIf path="" exists="true"/>}. */
	private static final int ERROR_CONDITION_MARKUP = 32;

	private final SizeLimit limit;

	private final List<String> paths = new ArrayList<>();

	private final Deque<String> objectNames = new ArrayDeque<>();

	ErrorConditionPaths(SizeLimit limit) {
		this.limit = limit;
	}

	List<String> find(XmlElement successBody, XmlElement failBody) {
		// A path into an array needs an index, which the old file does not have.
		if (failBody != null && !isArray(failBody) && (successBody == null || !isArray(successBody))) {
			collect(successBody, failBody, ROOT_BYTES);
		}
		return List.copyOf(paths);
	}

	private void collect(XmlElement success, XmlElement fail, long prefixBytes) {
		Map<String, XmlElement> own = fieldsByName(success);
		// Only the first field with a name: else a file with many equal names could make the search read 1 object of
		// the success body very many times.
		Set<String> searched = new HashSet<>();
		for (XmlElement field : fail.children(FIELD)) {
			if (limit.passed()) {
				return;
			}
			String name = field.attribute(NAME);
			if (name == null || name.isEmpty() || name.equals(ATTRIBUTES_FIELD) || name.equals(VALUE_FIELD)
					|| !searched.add(name)) {
				continue;
			}
			XmlElement successField = own.get(name);
			if (successField == null) {
				add(name, prefixBytes);
			}
			else if (isObject(successField) && isObject(field)) {
				objectNames.addLast(name);
				collect(successField, field, prefixBytes + stepBytes(name));
				objectNames.removeLast();
			}
		}
	}

	/**
	 * Writes the text of a path only within the limit: deep objects with long names can give paths that are far larger
	 * than the file.
	 */
	private void add(String name, long prefixBytes) {
		if (limit.add(ERROR_CONDITION_MARKUP + prefixBytes + stepBytes(name))) {
			StringBuilder path = new StringBuilder(ROOT);
			for (String objectName : objectNames) {
				appendStep(path, objectName);
			}
			paths.add(appendStep(path, name).toString());
		}
	}

	private static Map<String, XmlElement> fieldsByName(XmlElement parent) {
		Map<String, XmlElement> fields = new HashMap<>();
		if (parent != null) {
			for (XmlElement field : parent.children(FIELD)) {
				String name = field.attribute(NAME);
				if (name != null) {
					fields.putIfAbsent(name, field);
				}
			}
		}
		return fields;
	}

	private static boolean isArray(XmlElement part) {
		return ARRAY.equals(part.attribute(InvokerFormat.TYPE_ATTRIBUTE));
	}

	private static boolean isObject(XmlElement field) {
		return OBJECT.equals(field.attribute(InvokerFormat.TYPE_ATTRIBUTE))
				|| !isArray(field) && field.child(FIELD) != null;
	}

	private static StringBuilder appendStep(StringBuilder path, String name) {
		if (isPlain(name)) {
			return path.append('.').append(name);
		}
		path.append("['");
		for (int i = 0; i < name.length(); i++) {
			char character = name.charAt(i);
			if (character == '\\' || character == '\'') {
				path.append('\\');
			}
			path.append(character);
		}
		return path.append("']");
	}

	private static long stepBytes(String name) {
		if (isPlain(name)) {
			return 1 + SizeLimit.bytesOf(name);
		}
		long escaped = name.chars().filter(character -> character == '\\' || character == '\'').count();
		return 4 + SizeLimit.bytesOf(name) + escaped;
	}

	private static boolean isPlain(String name) {
		for (int i = 0; i < name.length(); i++) {
			char character = name.charAt(i);
			boolean letter = character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
					|| character == '_';
			if (!letter && !(i > 0 && character >= '0' && character <= '9')) {
				return false;
			}
		}
		return true;
	}

}
