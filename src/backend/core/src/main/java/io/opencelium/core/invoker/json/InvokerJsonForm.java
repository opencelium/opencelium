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

public final class InvokerJsonForm {

	/**
	 * {@link Class#getRecordComponents()} makes new objects at each call, and a model can have hundreds of thousands of
	 * records.
	 */
	private static final ClassValue<List<Component>> COMPONENTS = new ClassValue<>() {

		@Override
		protected List<Component> computeValue(Class<?> recordClass) {
			return Arrays.stream(recordClass.getRecordComponents()).map(Component::of).toList();
		}

	};

	private InvokerJsonForm() {
	}

	public static Map<String, Object> of(Invoker invoker) {
		return object(invoker);
	}

	public static Map<String, Object> of(Operation operation) {
		return object(operation);
	}

	public static XmlElement read(Map<String, Object> jsonForm) {
		return InvokerJsonReader.read(InvokerFormat.version1(), jsonForm);
	}

	public static String jsonPath(String elementPath) {
		return JsonPaths.of(InvokerFormat.version1(), elementPath);
	}

	/** Without the line of the error: a JSON form has no lines, and each element of its tree has the line 1. */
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
