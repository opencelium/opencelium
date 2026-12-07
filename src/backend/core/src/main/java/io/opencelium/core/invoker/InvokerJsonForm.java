package io.opencelium.core.invoker;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.common.invoker.Invoker;

/**
 * The JSON form of an invoker model, as the tree of maps, lists and values that the REST API writes. The fields have
 * the names of the record components, in their order. A part that the model does not have is not in the JSON form; an
 * empty list is an empty array. A decimal keeps each digit, so that a number of the file is not rounded.
 * <p>
 * A model can hold millions of records, so the components and their accessors are looked up once for each record
 * class. A lookup for each record would copy the components of the class and build a new accessor each time.
 */
final class InvokerJsonForm {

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
	static Map<String, Object> of(Invoker invoker) {
		return object(invoker);
	}

	private static Map<String, Object> object(Record model) {
		Map<String, Object> fields = new LinkedHashMap<>();
		for (Component component : COMPONENTS.get(model.getClass())) {
			Object value = component.valueOf(model);
			if (value != null) {
				fields.put(component.name(), json(value));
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
