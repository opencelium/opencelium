package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import io.opencelium.core.workflow.shared.WorkflowBody;

/// Core cannot know if a text is a credential, so only the name of the field, parameter or input decides.
public final class TypedCredentialRules {

	private static final List<String> WORDS_OF_A_CREDENTIAL = List.of("password", "passwd", "pwd", "passphrase",
			"secret", "token", "credential", "apikey", "accesskey", "privatekey", "subscriptionkey",
			"authorization");

	private static final Pattern SEPARATORS_OF_A_NAME = Pattern.compile("[-_. ]");

	private TypedCredentialRules() {
	}

	/// The draft must have passed the examination of a save, which also limits its levels.
	public static CheckResult warningsOf(Map<String, ?> draft) {
		Findings findings = new Findings(_ -> false, Set.of());
		JsonPart part = JsonPart.of(new WorkflowBody(Map.of(WorkflowRules.DRAFT, draft))).at(WorkflowRules.DRAFT);
		part.at(WorkflowRules.NODES)
			.children()
			.forEach(node -> NodeRules.typeOf(node).ifPresent(type -> {
				switch (type) {
					case OPERATION -> searchNode(node, true, findings);
					case REQUEST -> searchNode(node, false, findings);
					case SCRIPT, IF, LOOP, PARALLEL -> {
					}
				}
			}));
		// A run replaces no placeholder in an input of a script, also in an operation node.
		DraftScripts.of(part).inputs().forEach(inputs -> search(inputs, false, findings));
		return findings.toResult(List.of());
	}

	private static void searchNode(JsonPart node, boolean placeholders, Findings findings) {
		JsonPart url = node.at(NodeRules.URL);
		if (url.value() instanceof String text && hasATypedCredentialInItsQuery(text, placeholders)) {
			findings.addWarning(url, CheckCode.POSSIBLE_CREDENTIAL);
		}
		JsonPart request = node.at(NodeRules.REQUEST_VALUES);
		Stream.of(NodeRules.HEADER, NodeRules.QUERY, NodeRules.BODY)
			.map(request::at)
			.forEach(values -> search(values, placeholders, findings));
	}

	private static boolean hasATypedCredentialInItsQuery(String url, boolean placeholders) {
		return new NodeUrl(url, RequestRules.runValuesIn(url, placeholders))
			.anyQueryParameter((name, value) -> namesACredential(name) && isTyped(value.get(), placeholders));
	}

	private static void search(JsonPart part, boolean placeholders, Findings findings) {
		if (isExpressionOrScript(part)) {
			return;
		}
		part.children().forEach(child -> {
			if (hasTheNameOfACredential(child) && holdsATypedValue(child, placeholders)) {
				findings.addWarning(child, CheckCode.POSSIBLE_CREDENTIAL);
			}
			search(child, placeholders, findings);
		});
	}

	/// Stops at a name of a credential: a value below it counts only for that name. Thus each part is read only once
	/// here, also with many names of a credential above each other.
	private static boolean holdsATypedValue(JsonPart part, boolean placeholders) {
		return !isExpressionOrScript(part) && (isTyped(part.value(), placeholders) || part.children()
			.anyMatch(child -> !hasTheNameOfACredential(child) && holdsATypedValue(child, placeholders)));
	}

	/// The keys of an expression and of a script are no names that count. The inputs of a script have their own search.
	private static boolean isExpressionOrScript(JsonPart part) {
		return ScriptRules.isScript(part) || part.has(ExpressionRules.EXPRESSION);
	}

	private static boolean hasTheNameOfACredential(JsonPart part) {
		return part.step() instanceof String name && namesACredential(name);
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
