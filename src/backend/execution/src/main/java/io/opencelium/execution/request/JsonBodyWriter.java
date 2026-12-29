package io.opencelium.execution.request;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Items;

final class JsonBodyWriter implements BodyWriter {

	private static final String GRAPHQL_QUERY = "query";

	private static final ObjectMapper JSON = new ObjectMapper();

	@Override
	public RequestBody write(Body body, UnaryOperator<String> fill, RequestText text) {
		Object document = FieldShape.isArray(body.type()) ? array(body.fields(), body.items(), fill)
				: object(body.fields(), Boolean.TRUE.equals(body.graphql()), fill);
		try {
			JSON.writeValue(text, document);
			return new RequestBody(body.contentType(), text.text());
		}
		catch (IOException failure) {
			// The JSON library puts an exception of the text into its own exception.
			if (failure.getCause() instanceof RequestSizeException tooLarge) {
				throw tooLarge;
			}
			// No cause: the text of the exception can hold a value of the body.
			throw new IllegalStateException("The body of the request cannot be written as JSON.");
		}
	}

	private static Map<String, Object> object(List<Field> fields, boolean graphql, UnaryOperator<String> fill) {
		Map<String, Object> object = new LinkedHashMap<>();
		if (fields != null) {
			for (Field field : fields) {
				if (field.name() != null) {
					// The braces of a GraphQL query are no placeholders.
					Optional<Object> value = graphql && GRAPHQL_QUERY.equals(field.name())
							&& field.value() instanceof String query ? Optional.of(query) : member(field, fill);
					value.ifPresent(present -> object.put(field.name(), present));
				}
			}
		}
		return object;
	}

	private static List<Object> array(List<Field> indexedFields, Items items, UnaryOperator<String> fill) {
		List<Object> array = new ArrayList<>();
		for (Field field : FieldShape.indexed(indexedFields)) {
			// A JSON null, so that the next elements keep their places.
			array.add(member(field, fill).orElse(null));
		}
		if (items != null) {
			element(items, fill).ifPresent(array::add);
		}
		return array;
	}

	private static Optional<Object> member(Field field, UnaryOperator<String> fill) {
		if (FieldShape.isObject(field.type())) {
			Map<String, Object> object = object(field.fields(), false, fill);
			return FieldShape.isRequired(field) || !object.isEmpty() ? Optional.of(object) : Optional.empty();
		}
		if (FieldShape.isArray(field.type())) {
			List<Object> array = array(field.fields(), field.items(), fill);
			boolean hasValue = array.stream().anyMatch(Objects::nonNull);
			return FieldShape.isRequired(field) || hasValue ? Optional.of(array) : Optional.empty();
		}
		return DefaultValue.typed(field, fill);
	}

	private static Optional<Object> element(Items items, UnaryOperator<String> fill) {
		if (FieldShape.isObject(items.type())) {
			Map<String, Object> object = object(items.fields(), false, fill);
			return object.isEmpty() ? Optional.empty() : Optional.of(object);
		}
		if (FieldShape.isArray(items.type())) {
			List<Object> array = array(List.of(), items.items(), fill);
			return array.isEmpty() ? Optional.empty() : Optional.of(array);
		}
		return Optional.empty();
	}

}
