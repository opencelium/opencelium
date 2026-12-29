package io.opencelium.core.invoker.rules;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;
import io.opencelium.core.invoker.model.CheckErrorCode;

final class PlaceholderAndUrlRules implements RuleSet {

	private static final String URL = "url";

	private static final char QUERY = '?';

	static final String GRAPHQL_QUERY = "query";

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		Set<String> itemNames = new HashSet<>();
		for (ConfigItem item : invoker.config()) {
			itemNames.add(item.name());
		}
		Examination examination = new Examination(itemNames, errors);
		for (Operation operation : OperationsAndSteps.of(invoker)) {
			examination.operation(operation);
		}
	}

	private static final class Examination {

		private final Set<String> itemNames;

		private final RuleErrors errors;

		Examination(Set<String> itemNames, RuleErrors errors) {
			this.itemNames = itemNames;
			this.errors = errors;
		}

		void operation(Operation operation) {
			Request request = operation.request();
			placeholders(request, URL, request.url());
			if (request.url().indexOf(QUERY) >= 0) {
				errors.add(request, URL, CheckErrorCode.QUERY_IN_URL);
			}
			for (Parameter parameter : orEmpty(request.params())) {
				value(parameter, parameter.value());
				items(parameter.items());
			}
			headers(request.headers());
			body(request.schema());
			for (Response response : operation.responses()) {
				headers(response.headers());
				body(response.schema());
			}
		}

		private void headers(List<Header> headers) {
			for (Header header : orEmpty(headers)) {
				if (header.value() != null) {
					placeholders(header, null, header.value());
				}
			}
		}

		private void body(Body body) {
			if (body == null) {
				return;
			}
			boolean graphql = Boolean.TRUE.equals(body.graphql());
			for (Field field : orEmpty(body.fields())) {
				field(field, graphql && GRAPHQL_QUERY.equals(field.name()));
			}
			items(body.items());
		}

		private void fields(List<Field> fields) {
			for (Field field : orEmpty(fields)) {
				field(field, false);
			}
		}

		private void field(Field field, boolean queryText) {
			// The braces of a GraphQL query are no placeholders.
			if (!queryText) {
				value(field, field.value());
			}
			fields(field.fields());
			items(field.items());
		}

		private void items(Items items) {
			if (items != null) {
				fields(items.fields());
				items(items.items());
			}
		}

		private void value(Object part, Object value) {
			if (value instanceof String text) {
				placeholders(part, null, text);
			}
		}

		private void placeholders(Object part, String attribute, String text) {
			switch (PlaceholderText.examine(text, itemNames)) {
				case CORRECT -> {
				}
				case INCORRECT_PLACEHOLDER -> errors.add(part, attribute, CheckErrorCode.INVALID_PLACEHOLDER);
				case UNKNOWN_ITEM -> errors.add(part, attribute, CheckErrorCode.UNKNOWN_ITEM);
				case STEP_REFERENCE -> errors.add(part, attribute, CheckErrorCode.STEP_REFERENCE_NOT_ALLOWED);
			}
		}

		private static <T> List<T> orEmpty(List<T> list) {
			return list == null ? List.of() : list;
		}

	}

}
