package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.GlobalVariableReference;
import io.opencelium.execution.reference.ReferencePath;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestNodeAddress;

final class GlobalVariableRules {

	/**
	 * A run record repeats the path in each of its errors, and it must always have space in a document of the database.
	 */
	private static final int MAX_PATH_CHARACTERS = 5_000;

	/** A few long keys can be around very many texts, and the paths of all these texts would need gigabytes. */
	private static final int MAX_CHARACTERS_OF_ALL_PATHS = 10_000_000;

	private final Map<String, VariableFacts> factsByName;

	private final Findings findings;

	private final Map<Object, Optional<String>> addressesByAlias;

	/**
	 * The names have a map of their own and are no part of a common key: an HTTP client can choose many names with 1
	 * hash code, and a map stays fast then only with keys that have an order, such as a text.
	 */
	private final Map<Object, Map<String, Boolean>> permittedNamesByAlias = new HashMap<>();

	/**
	 * Reads the name of a header 1 time: the name can have 50,000 bytes, and 1 header can hold very many texts. By
	 * identity, as {@link JsonPart} says.
	 */
	private final Map<JsonPart, Boolean> credentialHeaders = new IdentityHashMap<>();

	private final Set<Object> nodesWithASecret = new HashSet<>();

	private GlobalVariableRules(Map<String, VariableFacts> factsByName, Map<Object, Optional<String>> addressesByAlias,
			Findings findings) {
		this.factsByName = factsByName;
		this.addressesByAlias = addressesByAlias;
		this.findings = findings;
	}

	static void examine(List<GlobalVariableText> texts,
			BiFunction<Map<String, Set<ReferencePath>>, Set<String>, Map<String, VariableFacts>> globalVariables,
			Findings findings) {
		Map<String, Set<ReferencePath>> pathsByName = new HashMap<>();
		texts.stream()
			.flatMap(text -> text.references().stream())
			.forEach(reference -> pathsByName.computeIfAbsent(reference.name(), _ -> new HashSet<>())
				.add(reference.path()));
		if (pathsByName.isEmpty()) {
			return;
		}
		Map<Object, Optional<String>> addressesByAlias = addressesByAlias(texts);
		Set<String> addresses = addressesByAlias.values()
			.stream()
			.flatMap(Optional::stream)
			.collect(Collectors.toSet());
		GlobalVariableRules rules = new GlobalVariableRules(globalVariables.apply(pathsByName, addresses),
				addressesByAlias, findings);
		texts.forEach(rules::globalVariables);
		// Only now the rules know each node with a secret: a reader can be before that node in the body.
		texts.forEach(rules::readsOfHeaders);
	}

	static Map<String, VariableFacts> eachUsable(Map<String, Set<ReferencePath>> pathsByName, Set<String> addresses) {
		return pathsByName.keySet()
			.stream()
			.collect(Collectors.toMap(Function.identity(), _ -> new VariableFacts(true, true, false, Set.of())));
	}

	static List<GlobalVariableReference> referencesOf(List<GlobalVariableText> texts) {
		List<GlobalVariableReference> references = new ArrayList<>();
		Map<String, String> pathsOfNodes = new HashMap<>();
		int characters = 0;
		for (GlobalVariableText text : texts) {
			JsonPart node = Findings.nodeOf(text.text());
			String alias = (String) node.step();
			List<String> steps = text.text().steps();
			String path;
			if (hasKeysTooLongForARun(steps) || characters > MAX_CHARACTERS_OF_ALL_PATHS) {
				path = pathsOfNodes.computeIfAbsent(alias, _ -> Findings.pointer(node.steps()));
			}
			else {
				path = Findings.pointer(steps);
				characters += path.length();
			}
			text.references()
				.stream()
				.map(GlobalParam::name)
				.distinct()
				.forEach(name -> references.add(new GlobalVariableReference(name, alias, path)));
		}
		return references;
	}

	/** The length of the keys decides, so that core makes no JSON Pointer with megabytes for each part. */
	static boolean hasKeysTooLongForARun(List<String> steps) {
		return steps.stream().mapToInt(String::length).sum() > MAX_PATH_CHARACTERS;
	}

	private static Map<Object, Optional<String>> addressesByAlias(List<GlobalVariableText> texts) {
		Map<Object, Optional<String>> addresses = new HashMap<>();
		// By identity, as JsonPart says: all texts in the headers of a node have the same part.
		Set<JsonPart> examined = Collections.newSetFromMap(new IdentityHashMap<>());
		texts.stream()
			.filter(text -> !text.references().isEmpty())
			.map(GlobalVariableText::nodePart)
			.filter(examined::add)
			.flatMap(nodePart -> rawRequestWithHeaders(nodePart).stream())
			.forEach(node -> addresses.computeIfAbsent(node.step(), _ -> addressOf(node)));
		return addresses;
	}

	private void globalVariables(GlobalVariableText text) {
		Optional<JsonPart> nodeWithHeaders = NodeRules.nodeWithHeaders(text.nodePart());
		Set<CheckCode> codes = EnumSet.noneOf(CheckCode.class);
		boolean pathEmpty = false;
		boolean notSecret = false;
		for (GlobalParam reference : text.references()) {
			VariableFacts facts = factsByName.get(reference.name());
			if (facts.secret()) {
				// For a new or changed node of a sender without access, no finding may show that the name is a secret.
				// A node without a change has the secret already, so no sender may read its headers with a reference.
				nodeWithHeaders.filter(node -> facts.usable() || findings.isInUnchangedNode(node))
					.ifPresent(node -> nodesWithASecret.add(node.step()));
			}
			if (!facts.usable()) {
				// No other code for this reference: it would show that the global variable exists or that it is a
				// secret.
				codes.add(CheckCode.GLOBAL_VARIABLE_NOT_USABLE);
				continue;
			}
			if (!facts.insideLimit()) {
				codes.add(CheckCode.GLOBAL_VARIABLE_OUTSIDE_LIMIT);
			}
			if (facts.secret()) {
				placeOfASecret(text.nodePart(), reference.name(), facts.addresses()).ifPresent(codes::add);
			}
			notSecret |= !facts.secret();
			pathEmpty |= !reference.optional() && facts.pathsWithoutValue().contains(reference.path());
		}
		codes.forEach(code -> findings.addByChange(text.text(), code));
		if (pathEmpty) {
			// Only a warning, because the value can change before a run.
			findings.addWarning(text.text(), CheckCode.GLOBAL_VARIABLE_PATH_EMPTY);
		}
		if (notSecret && nodeWithHeaders.isPresent() && isInACredentialHeader(text)) {
			// Only a warning, because core does not know if the value is a credential.
			findings.addWarning(text.text(), CheckCode.CREDENTIAL_NOT_SECRET);
		}
	}

	private Optional<CheckCode> placeOfASecret(JsonPart nodePart, String name, Set<String> addresses) {
		Optional<JsonPart> rawRequest = rawRequestWithHeaders(nodePart);
		if (rawRequest.isEmpty()) {
			return Optional.of(CheckCode.SECRET_NOT_IN_HEADER);
		}
		Object alias = rawRequest.get().step();
		boolean permitted = permittedNamesByAlias.computeIfAbsent(alias, _ -> new HashMap<>())
			.computeIfAbsent(name, _ -> addressesByAlias.get(alias).filter(addresses::contains).isPresent());
		return permitted ? Optional.empty() : Optional.of(CheckCode.SECRET_ADDRESS_REFUSED);
	}

	private static Optional<JsonPart> rawRequestWithHeaders(JsonPart nodePart) {
		return NodeRules.nodeWithHeaders(nodePart)
			.filter(node -> NodeRules.typeOf(node).filter(NodeType.REQUEST::equals).isPresent());
	}

	private static Optional<String> addressOf(JsonPart rawRequest) {
		return rawRequest.at(NodeRules.URL).value() instanceof String url
				? RequestNodeAddress.of(url).map(RequestAddress::text) : Optional.empty();
	}

	private boolean isInACredentialHeader(GlobalVariableText text) {
		JsonPart header = text.text().path().get(text.nodePart().path().size());
		return credentialHeaders.computeIfAbsent(header, RequestRules::isCredentialHeader);
	}

	private void readsOfHeaders(GlobalVariableText text) {
		if (text.headersOf().stream().anyMatch(nodesWithASecret::contains)) {
			// An error also at a node without a change: the reference would copy the secret to another place.
			findings.add(text.text(), CheckCode.SECRET_READ_BY_REFERENCE);
		}
	}

}
