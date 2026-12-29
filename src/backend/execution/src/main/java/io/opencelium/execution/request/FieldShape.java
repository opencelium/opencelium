package io.opencelium.execution.request;

import java.util.Comparator;
import java.util.List;

import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.ValueType;

final class FieldShape {

	private FieldShape() {
	}

	static boolean isObject(String type) {
		return ValueType.OBJECT.typeName().equals(type);
	}

	static boolean isArray(String type) {
		return ValueType.ARRAY.typeName().equals(type);
	}

	static boolean isRequired(Field field) {
		return Boolean.TRUE.equals(field.required());
	}

	static List<Field> indexed(List<Field> fields) {
		if (fields == null) {
			return List.of();
		}
		return fields.stream()
			.filter(field -> field.index() != null)
			.sorted(Comparator.comparing(Field::index))
			.toList();
	}

	static List<Field> namedScalars(List<Field> fields) {
		if (fields == null) {
			return List.of();
		}
		return fields.stream()
			.filter(field -> field.name() != null && !isObject(field.type()) && !isArray(field.type()))
			.toList();
	}

}
