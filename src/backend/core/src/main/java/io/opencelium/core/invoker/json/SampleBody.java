package io.opencelium.core.invoker.json;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.ValueType;

final class SampleBody {

	private static final String ARRAY_TYPE = ValueType.ARRAY.typeName();

	private static final String OBJECT_TYPE = ValueType.OBJECT.typeName();

	private SampleBody() {
	}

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
