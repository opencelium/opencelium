package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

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

	FieldTable with(Field... more) {
		return new FieldTable(Stream.concat(fields.stream(), Stream.of(more)).toList());
	}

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

	record Field(String name, boolean necessary, BiConsumer<JsonPart, Findings> rule) {

		static Field necessary(String name, BiConsumer<JsonPart, Findings> rule) {
			return new Field(name, true, rule);
		}

		static Field optional(String name, BiConsumer<JsonPart, Findings> rule) {
			return new Field(name, false, rule);
		}

	}

}
