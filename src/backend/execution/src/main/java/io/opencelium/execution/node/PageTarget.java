package io.opencelium.execution.node;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.PaginationTarget;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.request.RequestNodeUrl;

/**
 * The target of a pagination: the place in the request of an {@code operation} node that gets the value of each page. The
 * node has the start value at this place, or else the invoker gives it as the default value of the place.
 */
sealed interface PageTarget {

	/** @return the default value of the target in the invoker; {@code null} for none */
	Object defaultValue();

	/** @return the field of the node at the target */
	NodeField fieldIn(NodeFields fields);

	/**
	 * @return the value of the node at the target; {@code null} for none. When a value around the target is open, it is
	 *         this {@link OpenValue}, because the target is a part of it.
	 */
	Object valueIn(NodeFields fields);

	/** @return a copy of the fields with another value at the target. The other fields keep their values and their order. */
	NodeFields with(NodeFields fields, Object value);

	/**
	 * @param texts gives the value of the run. The place of a value without one gets the error.
	 * @return the value at the target, as {@link #valueIn} describes it, with the value of the run
	 */
	default Object givenIn(NodeFields fields, NodeTexts texts) {
		return texts.given(valueIn(fields), fieldIn(fields));
	}

	/**
	 * Opens the values at the target and around it before the other fields have their turn, because they tell if the node
	 * has a start value.
	 *
	 * @param texts gives the values of the run
	 * @return the fields with these values; an {@link OpenValue} stays when the run does not give it
	 */
	default NodeFields opened(NodeFields fields, NodeTexts texts) {
		Object value = valueIn(fields);
		Object given = givenIn(fields, texts);
		return given == value ? fields : with(fields, given);
	}

	/**
	 * @return the field around the target that is no object, so that it cannot have the target; empty when each of them is
	 *         an object, {@code null}, missing or open
	 */
	default Optional<NodeField> closedParentIn(NodeFields fields) {
		return Optional.empty();
	}

	/** @return the name of the body field that is the target or has it inside; empty for a target outside the body */
	default Optional<String> nameInTheBody() {
		return Optional.empty();
	}

	/** @return {@code true} when the query of the URL also has the target */
	default boolean isInTheQueryOf(RequestNodeUrl url) {
		return false;
	}

	/**
	 * @return the fields with the start value of the invoker when the node has none, and with each missing object around
	 *         the target; the fields themselves when the invoker has none too, and when a value around the target is no
	 *         object
	 */
	default NodeFields completed(NodeFields fields) {
		return defaultValue() == null || valueIn(fields) != null || closedParentIn(fields).isPresent() ? fields
				: with(fields, defaultValue());
	}

	/**
	 * @param errors gets the error of the value around the target that is no object
	 * @return {@code true} when the fields can have a value at the target
	 */
	default boolean isPossibleIn(NodeFields fields, NodeErrors errors) {
		Optional<NodeField> closed = closedParentIn(fields);
		closed.ifPresent(errors::noObjectForThePagination);
		return closed.isEmpty();
	}

	/** @return the target of the pagination of the operation; empty when the pagination names none */
	static Optional<PageTarget> of(Operation operation) {
		Pagination pagination = operation.pagination();
		Request request = operation.request();
		if (pagination.param() != null) {
			return Optional.of(new OfQuery(pagination.param(), defaultOfParameter(request, pagination.param())));
		}
		if (pagination.header() != null) {
			return Optional.of(new OfHeader(pagination.header(), defaultOfHeader(request, pagination.header())));
		}
		if (pagination.field() != null) {
			Object defaultValue = PaginationTarget.fieldOf(request, pagination.field()).map(Field::value).orElse(null);
			return Optional.of(new OfBody(PaginationTarget.fieldNames(pagination.field()), defaultValue));
		}
		return Optional.empty();
	}

	private static Object defaultOfParameter(Request request, String name) {
		List<Parameter> parameters = request.params() == null ? List.of() : request.params();
		return parameters.stream()
			.filter(parameter -> name.equals(parameter.name()))
			.findFirst()
			.map(Parameter::value)
			.orElse(null);
	}

	private static Object defaultOfHeader(Request request, String name) {
		List<Header> headers = request.headers() == null ? List.of() : request.headers();
		return headers.stream()
			.filter(header -> name.equalsIgnoreCase(header.name()))
			.findFirst()
			.map(Header::value)
			.orElse(null);
	}

	/** A query parameter. */
	record OfQuery(String name, Object defaultValue) implements PageTarget {

		@Override
		public NodeField fieldIn(NodeFields fields) {
			return NodeField.queryParameter(name);
		}

		@Override
		public Object valueIn(NodeFields fields) {
			return fields.query().get(name);
		}

		@Override
		public NodeFields with(NodeFields fields, Object value) {
			Map<String, Object> query = new LinkedHashMap<>(fields.query());
			query.put(name, value);
			return fields.withQuery(query);
		}

		@Override
		public boolean isInTheQueryOf(RequestNodeUrl url) {
			return url.hasQueryParameter(name);
		}

		/** Only the name: the default value can be a cursor, and a log line shows a record. */
		@Override
		public String toString() {
			return "OfQuery[name=" + name + "]";
		}

	}

	/** A header, whose name is not case-sensitive. */
	record OfHeader(String name, Object defaultValue) implements PageTarget {

		@Override
		public NodeField fieldIn(NodeFields fields) {
			return NodeField.header(fields.headers().nameLike(name).orElse(name));
		}

		@Override
		public Object valueIn(NodeFields fields) {
			return fields.headers().value(name);
		}

		@Override
		public NodeFields with(NodeFields fields, Object value) {
			return fields.withHeaders(fields.headers().with(name, value));
		}

		/** Only the name: the default value can be a cursor, and a log line shows a record. */
		@Override
		public String toString() {
			return "OfHeader[name=" + name + "]";
		}

	}

	/**
	 * A field of the body.
	 *
	 * @param names the names from the body down to the field, the field last
	 */
	record OfBody(List<String> names, Object defaultValue) implements PageTarget {

		@Override
		public NodeField fieldIn(NodeFields fields) {
			return NodeField.bodyField(names);
		}

		@Override
		public Optional<String> nameInTheBody() {
			return Optional.of(names.getFirst());
		}

		@Override
		public Object valueIn(NodeFields fields) {
			return valueAt(fields, names.size());
		}

		@Override
		public Object givenIn(NodeFields fields, NodeTexts texts) {
			return texts.givenInTheBody(valueIn(fields));
		}

		@Override
		public NodeFields opened(NodeFields fields, NodeTexts texts) {
			NodeFields opened = fields;
			for (int depth = 0; depth <= names.size(); depth++) {
				Object value = valueAt(opened, depth);
				Object given = texts.givenInTheBody(value);
				if (given == RunValue.NULL_OF_A_REFERENCE) {
					// This is no start value and no object around it, so the invoker can give the start value. Only a form
					// does not accept it in a field, and the format is not known here.
					given = null;
					if (depth > 0) {
						opened = opened.withNullAtTheTarget();
					}
				}
				else if (depth < names.size()) {
					// The target itself stays 1 value of the run.
					given = RunValue.opened(given);
				}
				if (given != value) {
					opened = with(opened, depth, given);
				}
			}
			return opened;
		}

		/** @return the value after this number of the names, from the body down; the {@link OpenValue} around it, if any */
		private Object valueAt(NodeFields fields, int depth) {
			Object value = fields.body();
			for (String name : names.subList(0, depth)) {
				if (value instanceof OpenValue) {
					return value;
				}
				value = value instanceof Map<?, ?> object ? object.get(name) : null;
			}
			return value;
		}

		@Override
		public Optional<NodeField> closedParentIn(NodeFields fields) {
			Object value = fields.body();
			for (int i = 0; i < names.size() && value != null && !(value instanceof OpenValue); i++) {
				if (!(value instanceof Map<?, ?> object)) {
					return Optional.of(NodeField.bodyField(names.subList(0, i)));
				}
				value = object.get(names.get(i));
			}
			return Optional.empty();
		}

		/** Copies only the objects around the target, because a body can be large and a list can have many pages. */
		@Override
		public NodeFields with(NodeFields fields, Object value) {
			return with(fields, names.size(), value);
		}

		/** @param depth the number of the names from the body down to the value */
		private NodeFields with(NodeFields fields, int depth, Object value) {
			if (depth == 0) {
				return fields.withBody(value);
			}
			Map<String, Object> body = copyOf(fields.body());
			Map<String, Object> parent = body;
			for (String name : names.subList(0, depth - 1)) {
				Map<String, Object> child = copyOf(parent.get(name));
				parent.put(name, child);
				parent = child;
			}
			parent.put(names.get(depth - 1), value);
			return fields.withBody(body);
		}

		/** @return a copy of the object; an empty object for a value that is no object */
		private static Map<String, Object> copyOf(Object value) {
			Map<String, Object> copy = new LinkedHashMap<>();
			if (value instanceof Map<?, ?> object) {
				object.forEach((name, part) -> copy.put((String) name, part));
			}
			return copy;
		}

		/** Only the names: the default value can be a cursor, and a log line shows a record. */
		@Override
		public String toString() {
			return "OfBody[names=" + names + "]";
		}

	}

}
