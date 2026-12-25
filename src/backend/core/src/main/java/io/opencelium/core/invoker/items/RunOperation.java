package io.opencelium.core.invoker.items;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.PaginationTarget;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;

/**
 * Cuts an operation of an invoker to what the engine reads of it in a run. A node has its own request, and the job message
 * has the operation again for each node that names it, so each other part only makes the job message larger.
 */
final class RunOperation {

	private RunOperation() {
	}

	/**
	 * @return the operation with only its ID, its pagination, the target of the pagination in the request, and the status
	 *         and the error conditions of each response; empty when it has neither a pagination nor an error condition
	 */
	static Optional<Operation> of(Operation operation) {
		// A response without an error condition stays: without its status, the conditions of a range or of "default" apply.
		List<Response> responses = operation.responses() == null ? List.of()
				: operation.responses()
					.stream()
					.map(response -> new Response(response.status(), null, null, response.errorIfs()))
					.toList();
		Pagination pagination = operation.pagination();
		if (pagination == null && responses.stream()
			.allMatch(response -> response.errorIfs() == null || response.errorIfs().isEmpty())) {
			return Optional.empty();
		}
		Request target = pagination == null ? null : targetOf(pagination, operation.request());
		return Optional.of(new Operation(operation.id(), null, null, target, pagination, responses));
	}

	/** @return the request with only the target and its start value; {@code null} for a pagination without a target */
	private static Request targetOf(Pagination pagination, Request request) {
		if (pagination.param() != null) {
			return new Request(null, null,
					first(request.params(), parameter -> pagination.param().equals(parameter.name())), null, null);
		}
		if (pagination.header() != null) {
			return new Request(null, null, null,
					first(request.headers(), header -> pagination.header().equalsIgnoreCase(header.name())), null);
		}
		if (pagination.field() == null) {
			return null;
		}
		Body body = request.schema();
		return new Request(null, null, null, null, body == null ? null : new Body(body.contentType(), body.type(),
				body.graphql(), pathTo(PaginationTarget.fieldNames(pagination.field()), body.fields()), null));
	}

	/** @return the field with the first name, and in it only the fields down to the last name; empty without this field */
	private static List<Field> pathTo(List<String> names, List<Field> fields) {
		return first(fields, field -> field.index() == null && names.getFirst().equals(field.name())).stream()
			.map(field -> new Field(field.name(), null, field.type(), field.format(), field.required(), field.nullable(),
					names.size() == 1 ? null : pathTo(names.subList(1, names.size()), field.fields()), null,
					field.value()))
			.toList();
	}

	private static <T> List<T> first(List<T> parts, Predicate<T> condition) {
		return parts == null ? List.of() : parts.stream().filter(condition).limit(1).toList();
	}

}
