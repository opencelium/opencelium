package io.opencelium.core.invoker.json;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.InvokerFormat;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.ErrorField;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The JSON form of an invoker model, as the tree of maps, lists and values that the REST API writes, and the read of a
 * JSON form back into the element tree of the invoker format. The fields have the names of the record components, in
 * their order. A part that the model does not have is not in the JSON form; an empty list is an empty array. A decimal
 * keeps each digit, so that a number of the file is not rounded.
 * <p>
 * The shape of a body, the field {@code schema} of a request or a response, is followed by the field {@code body}: the
 * sample body that {@link SampleBody} builds from the shape. The sample is no component of the model, because the
 * engine reads the model and sends no sample. A body with a text or binary media type has no sample, so it has no
 * field {@code body}.
 * <p>
 * A model can hold millions of records, so the components and their accessors are looked up once for each record
 * class. A lookup for each record would copy the components of the class and build a new accessor each time.
 */
public final class InvokerJsonForm {

	private static final ClassValue<List<Component>> COMPONENTS = new ClassValue<>() {

		@Override
		protected List<Component> computeValue(Class<?> recordClass) {
			return Arrays.stream(recordClass.getRecordComponents()).map(Component::of).toList();
		}

	};

	private InvokerJsonForm() {
	}

	/**
	 * @param invoker the invoker model of a valid file
	 * @return the fields of the JSON object of the invoker
	 */
	public static Map<String, Object> of(Invoker invoker) {
		return object(invoker);
	}

	/**
	 * @param operation an operation of the model of a valid invoker
	 * @return the fields of the JSON object of the operation, as the JSON form of the invoker has it in the array
	 *         {@code operations}
	 */
	public static Map<String, Object> of(Operation operation) {
		return object(operation);
	}

	/**
	 * Reads a JSON form into the element tree of the invoker format, so that the check can examine it like a file. The
	 * sample body and the fields {@code key}, {@code owner} and {@code icon} are not read, and the reader judges no value:
	 * the check gives the errors.
	 *
	 * @param jsonForm the fields of the JSON object of an invoker, as a JSON parser gives them: maps, lists, texts,
	 *                 numbers that are exact decimals, booleans and {@code null}
	 * @return the root element of the tree
	 */
	public static XmlElement read(Map<String, Object> jsonForm) {
		return InvokerJsonReader.read(InvokerFormat.version1(), jsonForm);
	}

	/**
	 * @param elementPath the element path of an error of the check of a tree that {@link #read} made, in the XPath form
	 * @return the JSONPath of the part in the JSON form, with array indexes from 0, for example
	 *         {@code $.operations[1].id}
	 */
	public static String jsonPath(String elementPath) {
		return JsonPaths.of(InvokerFormat.version1(), elementPath);
	}

	/**
	 * The error field of an error of the check of a tree that {@link #read} made: the JSONPath of its part in the JSON
	 * form, and no line, because a JSON form has no lines.
	 *
	 * @param error an error of the check of a JSON form
	 * @return the error field for an error response
	 */
	public static ErrorField errorField(CheckError error) {
		return new ErrorField(null, error.path() == null ? null : jsonPath(error.path()), error.code().code(),
				error.code().message());
	}

	private static Map<String, Object> object(Record model) {
		Map<String, Object> fields = new LinkedHashMap<>();
		for (Component component : COMPONENTS.get(model.getClass())) {
			Object value = component.valueOf(model);
			if (value != null) {
				fields.put(component.name(), json(value));
				if (value instanceof Body body) {
					SampleBody.of(body).ifPresent(sample -> fields.put(JsonFields.SAMPLE_BODY, sample));
				}
			}
		}
		return fields;
	}

	private static Object json(Object value) {
		if (value instanceof Record model) {
			return object(model);
		}
		if (value instanceof List<?> list) {
			return list.stream().map(InvokerJsonForm::json).toList();
		}
		return value;
	}

	/** A component of a record class: its name and its accessor. */
	private record Component(String name, Method accessor) {

		static Component of(RecordComponent component) {
			return new Component(component.getName(), component.getAccessor());
		}

		Object valueOf(Record model) {
			try {
				return accessor.invoke(model);
			}
			catch (IllegalAccessException | InvocationTargetException ex) {
				throw new IllegalStateException("The model of the invoker has no readable component.");
			}
		}

	}

}
