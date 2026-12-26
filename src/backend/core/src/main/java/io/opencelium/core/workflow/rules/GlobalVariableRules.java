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

/**
 * The rules of the references to global variables. {@link ReferenceRules} finds the texts with these references, and the
 * caller knows the facts of each name for the OpenCelium user:
 * <ul>
 * <li>The OpenCelium user can use the global variable. An unknown name and a global variable without a sufficient access
 * level are the same case here, and of the other rules only the one of a read of the headers applies to them.</li>
 * <li>The workflow limit of the global variable permits the workflow. The next rules also apply when it does not, so that
 * the OpenCelium user sees each reason together.</li>
 * <li>A secret global variable is only in a header of a raw request, and only when the address of the node is an address
 * of the secret. A URL with a reference in its scheme, its host or its port has no address, and a URL that is a script has
 * none either, so the secret cannot go to it. A script gets no secret, so its inputs never hold one, also when the script
 * gives the value of such a header.</li>
 * <li>No reference reads the headers of the request of a node with a secret global variable in a header, because it would
 * copy the secret to another place. This rule applies to all headers of that node.</li>
 * <li>The path of a reference finds something in the value. This is only a warning, because the value can change before a
 * run. A reference with {@code ?} at its end permits a missing value.</li>
 * <li>A header that carries a credential has no global variable that is not secret. This is only a warning, because these
 * rules do not know if the value is a credential.</li>
 * </ul>
 * The facts can change after a save, so a finding of the first 3 rules is only a warning at a node without a change. For
 * some changes, {@link WorkflowRules} makes a finding of the first rule an error at each node. A read of the headers is
 * always an error at each node, because the secret must not go to another place. A text gives each code 1 time, as
 * {@link ReferenceRules} says.
 * <p>
 * An OpenCelium user who cannot use a global variable must not learn from a finding that its name is a secret. The rule
 * of a read of the headers is the 1 exception, and only for a node without a change: its stored header still holds the
 * secret. A new or changed node with that name gets no finding of this rule, so a workflow that an OpenCelium user builds
 * to test a name shows nothing.
 * <p>
 * A workflow can have megabytes in 1 text, in 1 URL or in 1 name of a header, and hundreds of thousands of references. So
 * these rules read each URL and each name of a header 1 time, they compare the address of a node 1 time with the addresses
 * of each secret in its headers, and they compare no reference with each node.
 * <p>
 * For the start of a run, they only give the references with their places, and the caller examines the global variables.
 */
final class GlobalVariableRules {

	/**
	 * The most characters of the keys in the path of 1 reference. A run record repeats the path in each error, so with this
	 * limit it always has space for all its errors.
	 */
	private static final int MAX_PATH_CHARACTERS = 5_000;

	/**
	 * The most characters of the paths of all references of a workflow together. The paths of a usual workflow have fewer
	 * characters. But a few long keys can be around very many texts, and these paths would need gigabytes.
	 */
	private static final int MAX_CHARACTERS_OF_ALL_PATHS = 10_000_000;

	private final Map<String, VariableFacts> factsByName;

	private final Findings findings;

	/** The address of each raw request with a global variable in a header, by alias; empty for a URL without one. */
	private final Map<Object, Optional<String>> addressesByAlias;

	/**
	 * Tells for each of these raw requests, by alias, and for the name of each secret in its headers if the secret can go
	 * to the address of the node. The names have a map of their own and are no part of a common key: an HTTP client can
	 * choose many names with 1 hash code, and a map stays fast then only with keys that have an order, such as a text.
	 */
	private final Map<Object, Map<String, Boolean>> permittedNamesByAlias = new HashMap<>();

	/**
	 * Tells for a header with a global variable that is not secret if it carries a credential. The key is the header
	 * itself and not its name, because the comparison of 2 long names needs much time.
	 */
	private final Map<JsonPart, Boolean> credentialHeaders = new IdentityHashMap<>();

	/** The alias of each node whose headers no reference can read. */
	private final Set<Object> nodesWithASecret = new HashSet<>();

	private GlobalVariableRules(Map<String, VariableFacts> factsByName, Map<Object, Optional<String>> addressesByAlias,
			Findings findings) {
		this.factsByName = factsByName;
		this.addressesByAlias = addressesByAlias;
		this.findings = findings;
	}

	/**
	 * @param texts           the texts of the nodes that name a global variable or read the headers of a request
	 * @param globalVariables gives the facts of each name, from the names with the paths of their references and from the
	 *                        address of each raw request with a global variable in a header; called 1 time with all
	 *                        names, and not without a name, because a call can be a query of the database
	 */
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

	/**
	 * The facts for an examination without an OpenCelium user: each name is a usable global variable without a workflow
	 * limit that is not secret, and each path finds a value.
	 */
	static Map<String, VariableFacts> eachUsable(Map<String, Set<ReferencePath>> pathsByName, Set<String> addresses) {
		return pathsByName.keySet()
			.stream()
			.collect(Collectors.toMap(Function.identity(), _ -> new VariableFacts(true, true, false, Set.of())));
	}

	/**
	 * Gives the names in the texts of a stored workflow with their places. The place of a text is its JSON Pointer. A text
	 * gets the JSON Pointer of its node instead when the keys on the way to it have more than
	 * {@value #MAX_PATH_CHARACTERS} characters together, and after {@value #MAX_CHARACTERS_OF_ALL_PATHS} characters in the
	 * JSON Pointers of the earlier texts.
	 *
	 * @param texts the texts of the nodes that name a global variable
	 * @return each name of each text, 1 time for each text, in the order of the texts
	 */
	static List<GlobalVariableReference> referencesOf(List<GlobalVariableText> texts) {
		List<GlobalVariableReference> references = new ArrayList<>();
		Map<String, String> pathsOfNodes = new HashMap<>();
		int characters = 0;
		for (GlobalVariableText text : texts) {
			JsonPart node = Findings.nodeOf(text.text());
			String alias = (String) node.step();
			List<String> steps = text.text().steps();
			String path;
			// The length of the keys decides, so that no JSON Pointer with megabytes is made for each text.
			if (steps.stream().mapToInt(String::length).sum() > MAX_PATH_CHARACTERS
					|| characters > MAX_CHARACTERS_OF_ALL_PATHS) {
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

	/**
	 * The address of each raw request with a global variable in a header. The rules do not know yet which global variable
	 * is secret, because the question for the facts needs these addresses.
	 */
	private static Map<Object, Optional<String>> addressesByAlias(List<GlobalVariableText> texts) {
		Map<Object, Optional<String>> addresses = new HashMap<>();
		// All texts in the headers of a node have the same part, and the comparison of 2 long aliases needs much time.
		Set<JsonPart> examined = Collections.newSetFromMap(new IdentityHashMap<>());
		texts.stream()
			.filter(text -> !text.references().isEmpty())
			.map(GlobalVariableText::nodePart)
			.filter(examined::add)
			.flatMap(nodePart -> rawRequestWithHeaders(nodePart).stream())
			.forEach(node -> addresses.computeIfAbsent(node.step(), _ -> addressOf(node)));
		return addresses;
	}

	/** Examines the references of the text to global variables, and keeps the alias of a node with a secret. */
	private void globalVariables(GlobalVariableText text) {
		Optional<JsonPart> nodeWithHeaders = NodeRules.nodeWithHeaders(text.nodePart());
		Set<CheckCode> codes = EnumSet.noneOf(CheckCode.class);
		boolean pathEmpty = false;
		boolean notSecret = false;
		for (GlobalParam reference : text.references()) {
			VariableFacts facts = factsByName.get(reference.name());
			if (facts.secret()) {
				nodeWithHeaders.filter(node -> facts.usable() || findings.isInUnchangedNode(node))
					.ifPresent(node -> nodesWithASecret.add(node.step()));
			}
			if (!facts.usable()) {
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
			findings.addWarning(text.text(), CheckCode.GLOBAL_VARIABLE_PATH_EMPTY);
		}
		if (notSecret && nodeWithHeaders.isPresent() && isInACredentialHeader(text)) {
			findings.addWarning(text.text(), CheckCode.CREDENTIAL_NOT_SECRET);
		}
	}

	/**
	 * @param nodePart  the part of a node that holds a reference to a secret
	 * @param name      the name of the secret global variable
	 * @param addresses the addresses of the question for the facts that the secret has
	 * @return the code of the rule that the place breaks; empty for a correct place
	 */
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

	/** @return the node when it is a raw request and the part is in its headers; empty for each other part */
	private static Optional<JsonPart> rawRequestWithHeaders(JsonPart nodePart) {
		return NodeRules.nodeWithHeaders(nodePart)
			.filter(node -> NodeRules.typeOf(node).filter(NodeType.REQUEST::equals).isPresent());
	}

	private static Optional<String> addressOf(JsonPart rawRequest) {
		return rawRequest.at(NodeRules.URL).value() instanceof String url
				? RequestNodeAddress.of(url).map(RequestAddress::text) : Optional.empty();
	}

	/** @param text a text in the headers of a request, at each depth of the value of a header */
	private boolean isInACredentialHeader(GlobalVariableText text) {
		JsonPart header = text.text().path().get(text.nodePart().path().size());
		return credentialHeaders.computeIfAbsent(header, RequestRules::isCredentialHeader);
	}

	private void readsOfHeaders(GlobalVariableText text) {
		if (text.headersOf().stream().anyMatch(nodesWithASecret::contains)) {
			findings.add(text.text(), CheckCode.SECRET_READ_BY_REFERENCE);
		}
	}

}
