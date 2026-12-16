package io.opencelium.execution.request;

import java.util.Comparator;
import java.util.List;

import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.ValueType;

/** The questions that the body writers ask about the type and the place of a field. */
final class FieldShape {

	private FieldShape() {
	}

	/** @param type the name of the type of a body, a field or an {@code items}; {@code null} for a text */
	static boolean isObject(String type) {
		return ValueType.OBJECT.typeName().equals(type);
	}

	/** @param type the name of the type of a body, a field or an {@code items}; {@code null} for a text */
	static boolean isArray(String type) {
		return ValueType.ARRAY.typeName().equals(type);
	}

	static boolean isRequired(Field field) {
		return Boolean.TRUE.equals(field.required());
	}

	/**
	 * @param fields the child fields of an array; {@code null} when there is none
	 * @return the indexed fields in the order of their indexes
	 */
	static List<Field> indexed(List<Field> fields) {
		if (fields == null) {
			return List.of();
		}
		return fields.stream()
			.filter(field -> field.index() != null)
			.sorted(Comparator.comparing(Field::index))
			.toList();
	}

	/**
	 * @param fields the child fields of an object or of the body; {@code null} when there is none
	 * @return the fields with a name whose type is no object and no array, in the order of the file
	 */
	static List<Field> namedScalars(List<Field> fields) {
		if (fields == null) {
			return List.of();
		}
		return fields.stream()
			.filter(field -> field.name() != null && !isObject(field.type()) && !isArray(field.type()))
			.toList();
	}

}
