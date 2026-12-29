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

sealed interface PageTarget {

	/** No text form of a target may show it: it can be a cursor, and a log line can show the text of a record. */
	Object defaultValue();

	NodeField fieldIn(NodeFields fields);

	/** Can be the {@link OpenValue} of a value around the target, because the target is a part of it. */
	Object valueIn(NodeFields fields);

	NodeFields with(NodeFields fields, Object value);

	default Object givenIn(NodeFields fields, NodeTexts texts) {
		return texts.given(valueIn(fields), fieldIn(fields));
	}

	default NodeFields opened(NodeFields fields, NodeTexts texts) {
		Object value = valueIn(fields);
		Object given = givenIn(fields, texts);
		return given == value ? fields : with(fields, given);
	}

	default Optional<NodeField> closedParentIn(NodeFields fields) {
		return Optional.empty();
	}

	default Optional<String> nameInTheBody() {
		return Optional.empty();
	}

	default boolean isInTheQueryOf(RequestNodeUrl url) {
		return false;
	}

	default NodeFields completed(NodeFields fields) {
		return defaultValue() == null || valueIn(fields) != null || closedParentIn(fields).isPresent() ? fields
				: with(fields, defaultValue());
	}

	default boolean isPossibleIn(NodeFields fields, NodeErrors errors) {
		Optional<NodeField> closed = closedParentIn(fields);
		closed.ifPresent(errors::noObjectForThePagination);
		return closed.isEmpty();
	}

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

		@Override
		public String toString() {
			return "OfQuery[name=" + name + "]";
		}

	}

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

		@Override
		public String toString() {
			return "OfHeader[name=" + name + "]";
		}

	}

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
			return texts.givenInJson(valueIn(fields));
		}

		@Override
		public NodeFields opened(NodeFields fields, NodeTexts texts) {
			NodeFields opened = fields;
			for (int depth = 0; depth <= names.size(); depth++) {
				Object value = valueAt(opened, depth);
				Object given = texts.givenInJson(value);
				if (given == RunValue.NULL_OF_A_REFERENCE) {
					// No start value of the node, so the invoker can give it. Only a form does not accept this null in
					// a field, and the format is not known here.
					given = null;
					if (depth > 0) {
						opened = opened.withNullAtTheTarget();
					}
				}
				else if (depth < names.size()) {
					given = RunValue.opened(given);
				}
				if (given != value) {
					opened = with(opened, depth, given);
				}
			}
			return opened;
		}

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

		private static Map<String, Object> copyOf(Object value) {
			Map<String, Object> copy = new LinkedHashMap<>();
			if (value instanceof Map<?, ?> object) {
				object.forEach((name, part) -> copy.put((String) name, part));
			}
			return copy;
		}

		@Override
		public String toString() {
			return "OfBody[names=" + names + "]";
		}

	}

}
