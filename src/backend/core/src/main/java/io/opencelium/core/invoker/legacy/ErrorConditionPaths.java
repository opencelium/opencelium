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

/**
 * The paths of the error conditions that an old {@code fail} gives to the response that it shares with an old
 * {@code success} of the same status. An error condition stands for a field that only the {@code fail} body has: when
 * the response has that field, the call failed.
 * <p>
 * The search goes through the fields of the 2 bodies by name. A field that only the {@code fail} body has gives the path
 * <code>body.$.a.b</code>, with the names of the objects that both bodies have, and no path for its child fields. A name
 * that is no plain name, because it has another character than ASCII letters, digits and {@code _} or starts with a
 * digit, has the bracket form <code>body.$.data['error-info']</code>, with <code>\</code> before each <code>'</code> and
 * each <code>\</code>. An array is not searched, and a body that is an array gives no path, because a path into its
 * elements needs an index that the old file does not have. The fields {@code __oc__attributes} and {@code __oc__value}
 * are no data of the response, so they give no path. When 1 object of the {@code fail} body has more than 1 field with a
 * name, only the first one is searched, so that each object of the 2 bodies is read once.
 * <p>
 * The cost is linear in the size of the 2 bodies, and no step of the search copies the path of its object: the search
 * keeps the names of the objects that it passed and the number of bytes that their path has. A path counts against the
 * size limit of the conversion with the bytes of its element <code>&lt;errorIf path="" exists="true"/&gt;</code>, which
 * is at least 32 bytes, and the bytes of its path, and the search writes the text of a path only after the limit
 * accepted its count. So the text that the search writes is at most as large as the limit, and the search stops at the
 * first path after the count passed the limit. A search makes 1 object: it holds the paths that it has found and the
 * names of the objects that it is in.
 */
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

	/** The names of the objects that the search is in, from the body to the innermost object. */
	private final Deque<String> objectNames = new ArrayDeque<>();

	/** @param limit the count of the bytes that the conversion adds to the XML form */
	ErrorConditionPaths(SizeLimit limit) {
		this.limit = limit;
	}

	/**
	 * @param successBody the old body of the {@code success}; {@code null} when it has none
	 * @param failBody    the old body of the {@code fail}; {@code null} when it has none
	 * @return the paths of the fields that only the {@code fail} body has, in the order of the file; empty when there is
	 *         none, and incomplete when the count passed the size limit
	 */
	List<String> find(XmlElement successBody, XmlElement failBody) {
		if (failBody != null && !isArray(failBody) && (successBody == null || !isArray(successBody))) {
			collect(successBody, failBody, ROOT_BYTES);
		}
		return List.copyOf(paths);
	}

	/**
	 * @param success     an old body or field of the {@code success}; {@code null} when it has none
	 * @param fail        the old body or field of the {@code fail} with the same name
	 * @param prefixBytes the bytes of the path of the 2 parts
	 */
	private void collect(XmlElement success, XmlElement fail, long prefixBytes) {
		Map<String, XmlElement> own = fieldsByName(success);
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

	/** Counts the path of the field and, when the count is within the limit, keeps the path. */
	private void add(String name, long prefixBytes) {
		if (limit.add(ERROR_CONDITION_MARKUP + prefixBytes + stepBytes(name))) {
			StringBuilder path = new StringBuilder(ROOT);
			for (String objectName : objectNames) {
				appendStep(path, objectName);
			}
			paths.add(appendStep(path, name).toString());
		}
	}

	/**
	 * @param parent an old body or field; {@code null} when there is none
	 * @return the first child field with each name, found by its name, so that a body with many fields costs a time that
	 *         grows with their number and not with its square; empty for no parent
	 */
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

	/** @return {@code true} for a field of the type {@code object} and for a field that is no array and has child fields */
	private static boolean isObject(XmlElement field) {
		return OBJECT.equals(field.attribute(InvokerFormat.TYPE_ATTRIBUTE))
				|| !isArray(field) && field.child(FIELD) != null;
	}

	/** Appends the dot form of the step for a plain name, else the bracket form. */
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

	/** @return the bytes in UTF-8 of the step that {@link #appendStep} writes for the name */
	private static long stepBytes(String name) {
		if (isPlain(name)) {
			return 1 + SizeLimit.bytesOf(name);
		}
		long escaped = name.chars().filter(character -> character == '\\' || character == '\'').count();
		return 4 + SizeLimit.bytesOf(name) + escaped;
	}

	/** @return {@code true} for ASCII letters, digits and {@code _}, not starting with a digit */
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
