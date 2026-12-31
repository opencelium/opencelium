package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import io.opencelium.core.workflow.shared.WorkflowBody;

/// Core cannot know if a text is a credential, so only the name of a field or of a query parameter decides.
public final class TypedCredentialRules {

	private static final List<String> WORDS_OF_A_CREDENTIAL = List.of("password", "passwd", "pwd", "passphrase",
			"secret", "token", "credential", "apikey", "accesskey", "privatekey", "subscriptionkey");

	private static final Pattern SEPARATORS_OF_A_NAME = Pattern.compile("[-_. ]");

	private TypedCredentialRules() {
	}

	/// The draft must have passed the examination of a save, which also limits its levels.
	public static CheckResult warningsOf(Map<String, ?> draft) {
		Findings findings = new Findings(_ -> false, Set.of());
		JsonPart.of(new WorkflowBody(Map.of(WorkflowRules.DRAFT, draft)))
			.at(WorkflowRules.DRAFT)
			.at(WorkflowRules.NODES)
			.children()
			.forEach(node -> NodeRules.typeOf(node).ifPresent(type -> {
				switch (type) {
					case OPERATION -> searchNode(node, true, findings);
					case REQUEST -> searchNode(node, false, findings);
					case SCRIPT, IF, LOOP, PARALLEL -> {
					}
				}
			}));
		return findings.toResult(List.of());
	}

	private static void searchNode(JsonPart node, boolean placeholders, Findings findings) {
		JsonPart url = node.at(NodeRules.URL);
		if (url.value() instanceof String text && hasATypedCredentialInItsQuery(text, placeholders)) {
			findings.addWarning(url, CheckCode.POSSIBLE_CREDENTIAL);
		}
		JsonPart request = node.at(NodeRules.REQUEST_VALUES);
		Stream.of(NodeRules.HEADER, NodeRules.QUERY)
			.map(request::at)
			.flatMap(RequestRules::valuesByName)
			.forEach(value -> field(value, placeholders, findings));
		fieldsOfTheBody(request.at(NodeRules.BODY), placeholders, findings);
	}

	private static boolean hasATypedCredentialInItsQuery(String url, boolean placeholders) {
		return new NodeUrl(url, RequestRules.runValuesIn(url, placeholders))
			.anyQueryParameter((name, value) -> namesACredential(name) && isTyped(value.get(), placeholders));
	}

	private static void fieldsOfTheBody(JsonPart value, boolean placeholders, Findings findings) {
		// The keys of an expression and of a script are no fields of the body.
		if (ScriptRules.isScript(value) || value.has(ExpressionRules.EXPRESSION)) {
			return;
		}
		value.children().forEach(child -> {
			if (child.step() instanceof String) {
				field(child, placeholders, findings);
			}
			fieldsOfTheBody(child, placeholders, findings);
		});
	}

	private static void field(JsonPart field, boolean placeholders, Findings findings) {
		if (namesACredential((String) field.step()) && isTyped(field.value(), placeholders)) {
			findings.addWarning(field, CheckCode.POSSIBLE_CREDENTIAL);
		}
	}

	private static boolean namesACredential(String name) {
		String compared = SEPARATORS_OF_A_NAME.matcher(name).replaceAll("").toLowerCase(Locale.ROOT);
		return WORDS_OF_A_CREDENTIAL.stream().anyMatch(compared::contains);
	}

	private static boolean isTyped(Object value, boolean placeholders) {
		return value instanceof Number || value instanceof String text && !text.isEmpty()
				&& RequestRules.runValuesIn(text, placeholders).isEmpty();
	}

}
