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

/**
 * The rules of the placeholders and of the URL of a request, of an operation and of an authentication step:
 * <ul>
 * <li>A placeholder can occur in the URL of a request, in the value of a header of a request or of a response, and in
 * the default value of a parameter or of a field, also of a child field and of a field in {@code items}. In each other
 * part a brace is plain text. The field {@code query} of a GraphQL body holds the query text without placeholders, so
 * its value is read as plain text too; its other fields are not.</li>
 * <li>A text with an incorrect placeholder, as {@link PlaceholderText} defines it, has the error
 * {@link CheckErrorCode#INVALID_PLACEHOLDER} and no other placeholder error.</li>
 * <li>A step reference does not occur in these texts, so a text with an unescaped opening brace followed by {@code #}
 * has the error {@link CheckErrorCode#STEP_REFERENCE_NOT_ALLOWED} and no other placeholder error, also when the
 * reference is incomplete and when a placeholder before it names no item. An incorrect placeholder before the step
 * reference has its own error.</li>
 * <li>A placeholder names an item of the config, which can come after the placeholder in the file. A text has 1 error
 * {@link CheckErrorCode#UNKNOWN_ITEM}, also when several of its placeholders name no item: the error names the text,
 * and it holds no part of it.</li>
 * <li>The URL of a request has no query string, so it has no {@code ?}.</li>
 * </ul>
 * A default value of an integer, a number or a boolean that is 1 placeholder is a text in the model, so the rules
 * examine it like the other texts. The texts of an authentication step are examined like the texts of an operation, and
 * a placeholder in them can name each item of the config, also a private one. The rule set reads the texts of the
 * requests only, and no text of an item.
 * <p>
 * A text can be megabytes long, so the rule set reads each text once with {@link PlaceholderText#examine}, which builds
 * no list and throws no exception.
 */
final class PlaceholderAndUrlRules implements RuleSet {

	private static final String URL = "url";

	private static final char QUERY = '?';

	/** The name of the field that holds the query of a GraphQL body. */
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

	/** The walk through the model of 1 file: the names of its items and the collector that gets the errors. */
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

		/**
		 * @param queryText {@code true} for the field that holds the query of a GraphQL body: its value is plain text,
		 *                  and the fields and the items below it are read as always
		 */
		private void field(Field field, boolean queryText) {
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

		/** The value of a parameter or of a field is a text, or a number or a boolean, which has no placeholder. */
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

		/** The list of an optional list element is {@code null} when the file does not give the element. */
		private static <T> List<T> orEmpty(List<T> list) {
			return list == null ? List.of() : list;
		}

	}

}
