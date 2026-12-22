package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The fields of 1 kind of object in a workflow, each with the rule of its value. The examination of an object names
 * each missing necessary field and each field that the table does not have, and gives each other field to its rule. The
 * value of an unknown field is not examined: the field itself is the error.
 */
final class FieldTable {

	private final List<Field> fields;

	private final Set<String> names;

	private FieldTable(List<Field> fields) {
		this.fields = fields;
		this.names = fields.stream().map(Field::name).collect(Collectors.toUnmodifiableSet());
	}

	static FieldTable of(Field... fields) {
		return new FieldTable(List.of(fields));
	}

	/** @return a table with the fields of this table and with more fields */
	FieldTable with(Field... more) {
		return new FieldTable(Stream.concat(fields.stream(), Stream.of(more)).toList());
	}

	/** @param object a part that is a JSON object */
	void examine(JsonPart object, Findings errors) {
		for (Field field : fields) {
			JsonPart value = object.at(field.name());
			if (object.has(field.name())) {
				field.rule().accept(value, errors);
			}
			else if (field.necessary()) {
				errors.add(value, CheckCode.MISSING_FIELD);
			}
		}
		object.children()
			.filter(part -> !names.contains(part.step()))
			.forEach(part -> errors.add(part, CheckCode.UNKNOWN_FIELD));
	}

	/**
	 * @param name      the key of the field in its object
	 * @param necessary {@code true} when the object must have the field
	 * @param rule      examines the value of the field, also a JSON {@code null}, and adds its errors
	 */
	record Field(String name, boolean necessary, BiConsumer<JsonPart, Findings> rule) {

		static Field necessary(String name, BiConsumer<JsonPart, Findings> rule) {
			return new Field(name, true, rule);
		}

		static Field optional(String name, BiConsumer<JsonPart, Findings> rule) {
			return new Field(name, false, rule);
		}

	}

}
