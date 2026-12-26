package io.opencelium.execution.request;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Items;

/**
 * Writes the body of a JSON media type, also a GraphQL body. The body is a JSON array when its type is {@code array},
 * else a JSON object; each of them is in the request, also without an element or a member.
 * <ul>
 * <li>A scalar field with a default value is a member in the JSON type of the value, and a scalar field without one is
 * not in the body.</li>
 * <li>An object field is in the body when it is required or when a child field gives a value, at each depth.</li>
 * <li>The elements of an array are its indexed fields in the order of their indexes, and then 1 element from its
 * {@code items} when the {@code items} is an object or an array that gives a value. An indexed field that gives no
 * value, also an indexed object that is not required and has no child value, is a JSON null in an array that is in the
 * body, so that the next elements keep their places. An array field is in the body when it is required or when at
 * least 1 indexed field or the element from its {@code items} gives a value.</li>
 * <li>The field {@code query} of a GraphQL body keeps its text as it is, because the braces of a query are no
 * placeholders.</li>
 * </ul>
 */
final class JsonBodyWriter implements BodyWriter {

	private static final String GRAPHQL_QUERY = "query";

	private static final ObjectMapper JSON = new ObjectMapper();

	@Override
	public RequestBody write(Body body, Function<String, String> itemValue, BodyText text) {
		Object document = FieldShape.isArray(body.type()) ? array(body.fields(), body.items(), itemValue)
				: object(body.fields(), Boolean.TRUE.equals(body.graphql()), itemValue);
		try {
			JSON.writeValue(text, document);
			return new RequestBody(body.contentType(), text.text());
		}
		catch (IOException failure) {
			// The library puts an exception of the text into its own exception.
			if (failure.getCause() instanceof RequestSizeException tooLarge) {
				throw tooLarge;
			}
			// No cause: the text of the exception can hold a value of the body.
			throw new IllegalStateException("The body of the request cannot be written as JSON.");
		}
	}

	/** @param graphql {@code true} for the top level of a GraphQL body, where the text of {@code query} stays as is */
	private static Map<String, Object> object(List<Field> fields, boolean graphql, Function<String, String> itemValue) {
		Map<String, Object> object = new LinkedHashMap<>();
		if (fields != null) {
			for (Field field : fields) {
				if (field.name() != null) {
					Optional<Object> value = graphql && GRAPHQL_QUERY.equals(field.name())
							&& field.value() instanceof String query ? Optional.of(query) : member(field, itemValue);
					value.ifPresent(present -> object.put(field.name(), present));
				}
			}
		}
		return object;
	}

	private static List<Object> array(List<Field> indexedFields, Items items, Function<String, String> itemValue) {
		List<Object> array = new ArrayList<>();
		for (Field field : FieldShape.indexed(indexedFields)) {
			array.add(member(field, itemValue).orElse(null));
		}
		if (items != null) {
			element(items, itemValue).ifPresent(array::add);
		}
		return array;
	}

	/** The value of a field; empty when the field is not in the body. */
	private static Optional<Object> member(Field field, Function<String, String> itemValue) {
		if (FieldShape.isObject(field.type())) {
			Map<String, Object> object = object(field.fields(), false, itemValue);
			return FieldShape.isRequired(field) || !object.isEmpty() ? Optional.of(object) : Optional.empty();
		}
		if (FieldShape.isArray(field.type())) {
			List<Object> array = array(field.fields(), field.items(), itemValue);
			boolean hasValue = array.stream().anyMatch(Objects::nonNull);
			return FieldShape.isRequired(field) || hasValue ? Optional.of(array) : Optional.empty();
		}
		return DefaultValue.typed(field, itemValue);
	}

	/** The element that the shape of the elements of an array gives; empty for a scalar or a shape without a value. */
	private static Optional<Object> element(Items items, Function<String, String> itemValue) {
		if (FieldShape.isObject(items.type())) {
			Map<String, Object> object = object(items.fields(), false, itemValue);
			return object.isEmpty() ? Optional.empty() : Optional.of(object);
		}
		if (FieldShape.isArray(items.type())) {
			List<Object> array = array(List.of(), items.items(), itemValue);
			return array.isEmpty() ? Optional.empty() : Optional.of(array);
		}
		return Optional.empty();
	}

}
