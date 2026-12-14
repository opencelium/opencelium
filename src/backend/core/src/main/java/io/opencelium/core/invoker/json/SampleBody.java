package io.opencelium.core.invoker.json;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.ValueType;
import io.opencelium.core.invoker.model.BodyKind;

/**
 * The sample body of a body of a valid invoker model: the tree of maps, lists and values that the JSON form of a
 * request or of a response shows next to the shape of its body. The workflow editor shows the sample, so that a user
 * can click a path in it. It is built from the fields and their default values:
 * <ul>
 * <li>An object, also a body without a type, is a map with 1 key for each named child field, in the order of the file.
 * The key is the name as it is, for example {@code @id}, {@code #text} and {@code p:item} in an XML body. An object
 * without a child field is an empty map.</li>
 * <li>An array is the samples of its indexed fields in the order of their indexes, and then 1 element from its
 * {@code items}. The name of an indexed field is not in the sample.</li>
 * <li>A field with a default value gives the value as the model holds it: a decimal with each digit of the number, a
 * boolean or a text. A default value that is 1 placeholder is the text of the placeholder.</li>
 * <li>A field or {@code items} of another type without a default value, also a file of a multipart body, gives
 * {@code null}.</li>
 * </ul>
 * A text or binary body has no sample. The sample is no part of the invoker model: the engine sends no sample body.
 * The nesting of the model is at most as deep as the parser lets the file be, so the build may recurse.
 */
final class SampleBody {

	private static final String ARRAY_TYPE = ValueType.ARRAY.typeName();

	private static final String OBJECT_TYPE = ValueType.OBJECT.typeName();

	private SampleBody() {
	}

	/**
	 * @param body a body of a valid invoker model
	 * @return the sample body: a map or a list; empty for a text or binary body
	 */
	static Optional<Object> of(Body body) {
		Optional<BodyKind> kind = BodyKind.of(body.contentType());
		if (kind.isEmpty() || kind.get() == BodyKind.TEXT) {
			return Optional.empty();
		}
		String type = body.type() == null ? OBJECT_TYPE : body.type();
		return Optional.of(shape(type, body.fields(), body.items(), null));
	}

	private static Object sample(Field field) {
		return shape(field.type(), field.fields(), field.items(), field.value());
	}

	private static Object sample(Items items) {
		return shape(items.type(), items.fields(), items.items(), null);
	}

	/**
	 * @param type   the name of the type; {@code null} for a text
	 * @param fields the child fields; {@code null} when there is none
	 * @param items  the shape of each element of an array; {@code null} when there is none
	 * @param value  the default value; {@code null} when there is none
	 */
	private static Object shape(String type, List<Field> fields, Items items, Object value) {
		if (ARRAY_TYPE.equals(type)) {
			return array(fields, items);
		}
		if (OBJECT_TYPE.equals(type)) {
			return object(fields);
		}
		return value;
	}

	private static Map<String, Object> object(List<Field> fields) {
		Map<String, Object> object = new LinkedHashMap<>();
		if (fields != null) {
			for (Field field : fields) {
				if (field.name() != null) {
					object.put(field.name(), sample(field));
				}
			}
		}
		return object;
	}

	private static List<Object> array(List<Field> fields, Items items) {
		List<Object> array = new ArrayList<>();
		if (fields != null) {
			fields.stream()
				.filter(field -> field.index() != null)
				.sorted(Comparator.comparing(Field::index))
				.forEach(field -> array.add(sample(field)));
		}
		if (items != null) {
			array.add(sample(items));
		}
		return array;
	}

}
