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
	NodeField fieldIn(FixedFields fields);

	/** @return the JSON value of the node at the target; {@code null} for none */
	Object valueIn(FixedFields fields);

	/** @return a copy of the fields with another value at the target. The other fields keep their values and their order. */
	FixedFields with(FixedFields fields, Object value);

	/**
	 * @return the field around the target that is no object, so that it cannot have the target; empty when each of them is
	 *         an object, {@code null} or missing
	 */
	default Optional<NodeField> closedParentIn(FixedFields fields) {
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
	default FixedFields completed(FixedFields fields) {
		return defaultValue() == null || valueIn(fields) != null || closedParentIn(fields).isPresent() ? fields
				: with(fields, defaultValue());
	}

	/**
	 * @param errors gets the error of the value around the target that is no object
	 * @return {@code true} when the fields can have a value at the target
	 */
	default boolean isPossibleIn(FixedFields fields, NodeErrors errors) {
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
		public NodeField fieldIn(FixedFields fields) {
			return NodeField.queryParameter(name);
		}

		@Override
		public Object valueIn(FixedFields fields) {
			return fields.query().get(name);
		}

		@Override
		public FixedFields with(FixedFields fields, Object value) {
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
		public NodeField fieldIn(FixedFields fields) {
			return NodeField.header(fields.headers().nameLike(name).orElse(name));
		}

		@Override
		public Object valueIn(FixedFields fields) {
			return fields.headers().value(name);
		}

		@Override
		public FixedFields with(FixedFields fields, Object value) {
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
		public NodeField fieldIn(FixedFields fields) {
			return NodeField.bodyField(names);
		}

		@Override
		public Object valueIn(FixedFields fields) {
			Object value = fields.body();
			for (String name : names) {
				value = value instanceof Map<?, ?> object ? object.get(name) : null;
			}
			return value;
		}

		@Override
		public Optional<NodeField> closedParentIn(FixedFields fields) {
			Object value = fields.body();
			for (int i = 0; i < names.size() && value != null; i++) {
				if (!(value instanceof Map<?, ?> object)) {
					return Optional.of(NodeField.bodyField(names.subList(0, i)));
				}
				value = object.get(names.get(i));
			}
			return Optional.empty();
		}

		/** Copies only the objects around the target, because a body can be large and a list can have many pages. */
		@Override
		public FixedFields with(FixedFields fields, Object value) {
			Map<String, Object> body = copyOf(fields.body());
			Map<String, Object> parent = body;
			for (String name : names.subList(0, names.size() - 1)) {
				Map<String, Object> child = copyOf(parent.get(name));
				parent.put(name, child);
				parent = child;
			}
			parent.put(names.getLast(), value);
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
