package io.opencelium.execution.node;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.NodeUrlText;

/**
 * The fields of 1 {@code request} node or {@code operation} node. After the preparation, a field has the JSON value of
 * the workflow, with an {@link OpenValue} in place of each value that only a run can give. After a fill, it has the
 * value of the run there, as a part of its own. Only a header with a secret global variable is still open then. The class
 * refuses a node with a part that the engine cannot read, so that no incorrect request goes out. It does not examine if a
 * value is correct. A refusal names only the field of the part and the alias, because a value of the node can be a
 * credential.
 * <p>
 * The fields are a copy, because each execution of the node reads them. The object does not change: a method gives other
 * fields as a new object.
 */
final class NodeFields {

	private static final String TYPE = "type";

	private static final String CONNECTOR = "connector";

	private static final String OPERATION = "operation";

	private static final String METHOD = "method";

	static final String URL = "url";

	static final String CONTENT_TYPE = "contentType";

	static final String REQUEST = "request";

	private static final String PATH = "path";

	private static final String QUERY = "query";

	private static final String HEADER = "header";

	private static final String BODY = "body";

	private final String alias;

	private final boolean operation;

	/** The placeholders of the items of the connector; a {@code request} node has none. */
	private final Placeholders placeholders;

	/** {@code null} for an operation without a pagination, and for a {@code request} node. */
	private final NodePagination pagination;

	private final Object method;

	private final Object url;

	/** The URL; {@code null} when the field is no text and no script. */
	private final NodeUrlText urlText;

	private final boolean hasContentType;

	private final Object contentType;

	/** The name of each part of the field {@code request} that the workflow has. */
	private final Set<String> partsOfTheWorkflow;

	/** The name of each field in the body of the workflow; empty for a body that is no object. */
	private final Set<String> bodyNamesOfTheWorkflow;

	private final Map<String, ?> path;

	private final Map<String, ?> query;

	private final NodeHeaders headers;

	private final boolean hasBody;

	private final Object body;

	/**
	 * {@code true} when the target of the pagination in the body, or a field around it, got {@code null} from a reference
	 * that does not permit it. The body then has the start value of the invoker there, or {@code null}.
	 */
	private final boolean hasNullAtTheTarget;

	/** @throws IllegalArgumentException as {@link NodeAction#prepare} describes it */
	NodeFields(NodeInput input) {
		alias = input.alias();
		Map<String, ?> node = input.node();
		operation = isAnOperation(node.get(TYPE));
		OpenValueReader reader = new OpenValueReader(input.secretVariables(), !operation);
		Set<String> items = operation ? itemsOf(input.connector()) : Set.of();
		placeholders = new Placeholders(items);
		pagination = operation ? paginationOf(input.connector().operation()) : null;
		method = node.get(METHOD);
		url = withoutAnExpression(node, URL, NodeField.URL, reader);
		hasContentType = node.containsKey(CONTENT_TYPE);
		contentType = withoutAnExpression(node, CONTENT_TYPE, NodeField.CONTENT_TYPE, reader);
		if (contentType instanceof OpenValue.OfScript) {
			throw refusal(CONTENT_TYPE);
		}
		Map<String, ?> request = objectAt(node, REQUEST, REQUEST);
		partsOfTheWorkflow = Set.copyOf(request.keySet());
		Map<String, ?> pathOfTheWorkflow = partOf(request, PATH);
		urlText = switch (node.get(URL)) {
			case String text -> operation ? NodeUrlText.ofOperationNode(text, items) : NodeUrlText.ofRequestNode(text);
			case null, default -> url instanceof OpenValue.OfScript ? NodeUrlText.ofAValueOfTheRun() : null;
		};
		if (urlText != null && !urlText.pathNames().equals(pathOfTheWorkflow.keySet())) {
			throw refusal(fieldOf(PATH));
		}
		path = withEach(pathOfTheWorkflow, (name, value) -> reader.read(value, NodeField.pathParameter(name),
				() -> refusal(fieldOf(PATH))));
		query = withEach(partOf(request, QUERY), (name, value) -> reader.read(value, NodeField.queryParameter(name),
				() -> refusal(fieldOf(QUERY))));
		// The other headers have no effect, so their values are not necessary.
		headers = new NodeHeaders(partOf(request, HEADER)).withEach((name, value) -> reader.read(value,
				NodeField.header(name), () -> refusal(fieldOf(HEADER))));
		hasBody = request.containsKey(BODY);
		body = reader.read(request.get(BODY), NodeField.BODY, () -> refusal(fieldOf(BODY)));
		bodyNamesOfTheWorkflow = !(body instanceof Map<?, ?> object) ? Set.of()
				: setOf(object.keySet().stream().map(String.class::cast));
		hasNullAtTheTarget = false;
	}

	/** The same fields with another URL, another media type, other parameters, other headers or another body. */
	private NodeFields(NodeFields other, NodeUrlText urlText, Object contentType, Map<String, ?> path,
			Map<String, ?> query, NodeHeaders headers, boolean hasBody, Object body, boolean hasNullAtTheTarget) {
		alias = other.alias;
		operation = other.operation;
		placeholders = other.placeholders;
		pagination = other.pagination;
		method = other.method;
		url = other.url;
		hasContentType = other.hasContentType;
		partsOfTheWorkflow = other.partsOfTheWorkflow;
		bodyNamesOfTheWorkflow = other.bodyNamesOfTheWorkflow;
		this.urlText = urlText;
		this.contentType = contentType;
		this.path = path;
		this.query = query;
		this.headers = headers;
		this.hasBody = hasBody;
		this.body = body;
		this.hasNullAtTheTarget = hasNullAtTheTarget;
	}

	private boolean isAnOperation(Object type) {
		return switch (type instanceof String text ? NodeType.of(text).orElse(null) : null) {
			case OPERATION -> true;
			case REQUEST -> false;
			case SCRIPT, IF, LOOP, PARALLEL -> throw refusal(TYPE);
			case null -> throw refusal(TYPE);
		};
	}

	/** @return the name of each item of the connector */
	private Set<String> itemsOf(NodeConnector connector) {
		if (connector == null) {
			throw refusal(CONNECTOR);
		}
		return connector.shared().itemNames();
	}

	/**
	 * Not {@link Collectors#toUnmodifiableSet}: an OpenCelium user can choose many names with 1 hash code, and only a
	 * {@link HashSet} stays fast then.
	 */
	private static Set<String> setOf(Stream<String> names) {
		Set<String> set = names.collect(Collectors.toCollection(HashSet::new));
		return Collections.unmodifiableSet(set);
	}

	private NodePagination paginationOf(Operation ofTheInvoker) {
		return ofTheInvoker == null || ofTheInvoker.pagination() == null ? null
				: NodePagination.of(ofTheInvoker).orElseThrow(() -> refusal(OPERATION));
	}

	/** Reads a field that is a text or a script of the workflow, so it cannot be an expression. */
	private Object withoutAnExpression(Map<String, ?> node, String name, NodeField field, OpenValueReader reader) {
		Object value = reader.read(node.get(name), field, () -> refusal(name));
		if (value instanceof OpenValue.OfExpression) {
			throw refusal(name);
		}
		return value;
	}

	/** @return {@code true} for an {@code operation} node, {@code false} for a {@code request} node */
	boolean areOfAnOperation() {
		return operation;
	}

	/** @return the pagination of the operation; empty for a node whose request gives 1 response */
	Optional<NodePagination> pagination() {
		return Optional.ofNullable(pagination);
	}

	/** @return the place that gets the value of each page; empty for a node without such a place */
	Optional<PageTarget> pageTarget() {
		return pagination().flatMap(NodePagination::target);
	}

	/** @param changed the URL of the node with the values of the run */
	NodeFields withUrl(NodeUrlText changed) {
		return new NodeFields(this, changed, contentType, path, query, headers, hasBody, body, hasNullAtTheTarget);
	}

	/** @return the fields for a request whose URL already has its path and its query */
	NodeFields withoutUrlParameters() {
		return new NodeFields(this, urlText, contentType, Map.of(), Map.of(), headers, hasBody, body, hasNullAtTheTarget);
	}

	/** @param changed the value of each query parameter by name */
	NodeFields withQuery(Map<String, ?> changed) {
		return new NodeFields(this, urlText, contentType, path, changed, headers, hasBody, body, hasNullAtTheTarget);
	}

	NodeFields withHeaders(NodeHeaders changed) {
		return new NodeFields(this, urlText, contentType, path, query, changed, hasBody, body, hasNullAtTheTarget);
	}

	/** @param changed the value of the body */
	NodeFields withBody(Object changed) {
		return new NodeFields(this, urlText, contentType, path, query, headers, true, changed, hasNullAtTheTarget);
	}

	/** @return the fields that remember the value {@code null} of a reference at the target of the pagination or around it */
	NodeFields withNullAtTheTarget() {
		return new NodeFields(this, urlText, contentType, path, query, headers, hasBody, body, true);
	}

	/**
	 * @param texts gives the values of the run, in which the examination found no error
	 * @return the fields with these values, except the URL, which {@link NodeUrl#filled} fills. A header with a secret
	 *         global variable stays open.
	 */
	NodeFields filledWith(NodeTexts texts) {
		UnaryOperator<Object> filled = texts::givenAtEachDepth;
		return new NodeFields(this, urlText, filled.apply(contentType), withEach(path, (_, value) -> filled.apply(value)),
				withEach(query, (_, value) -> filled.apply(value)),
				headers.withEach((_, value) -> filled.apply(value)), hasBody, filled.apply(body), hasNullAtTheTarget);
	}

	/**
	 * @param texts gives the text of each header
	 * @return the field {@code request} of these filled fields, with each part that the workflow has. When a header names a
	 *         secret global variable, the header part is only a mark.
	 */
	FilledRequest filledRequest(NodeTexts texts) {
		Map<String, Object> parts = new LinkedHashMap<>();
		if (partsOfTheWorkflow.contains(PATH)) {
			parts.put(PATH, jsonOf(path));
		}
		if (partsOfTheWorkflow.contains(QUERY)) {
			parts.put(QUERY, jsonOf(query));
		}
		if (partsOfTheWorkflow.contains(HEADER)) {
			parts.put(HEADER, secretVariables().isEmpty() ? headers.withPlaceholders(texts)
					: new FilledRequest.SecretPart());
		}
		if (partsOfTheWorkflow.contains(BODY)) {
			parts.put(BODY, jsonOf(body));
		}
		return new FilledRequest(parts);
	}

	/** @return the JSON value, in which each placeholder is still its text and an escaped one has no backslash */
	private Object jsonOf(Object value) {
		return RunValue.jsonOf(value, placeholders::withoutEscapes);
	}

	/** @return the placeholders that the values of the node can have */
	Placeholders placeholders() {
		return placeholders;
	}

	/**
	 * @return the name of each item that a value of the request names, in the order of the fields. A value that does not go
	 *         out names none: the fragment of the URL and a path parameter that only the fragment has, {@code contentType}
	 *         without a body, and a header that the HTTP client writes itself.
	 */
	Set<String> itemNames() {
		Set<String> names = new LinkedHashSet<>();
		if (urlText != null) {
			names.addAll(urlText.itemNames());
		}
		if (hasBody) {
			names.addAll(placeholders.namesIn(contentType));
		}
		Set<String> namesOfThePath = urlText == null ? Set.of() : urlText.pathCopies().keySet();
		path.forEach((name, value) -> {
			if (namesOfThePath.contains(name)) {
				names.addAll(placeholders.namesIn(value));
			}
		});
		query.values().forEach(value -> names.addAll(placeholders.namesIn(value)));
		headers.values().forEach(value -> names.addAll(placeholders.namesIn(value)));
		names.addAll(placeholders.namesIn(body));
		return names;
	}

	/** @return {@code true} when a field needs a value of the run */
	boolean areOpen() {
		return OpenValue.isIn(valuesOfTheFields());
	}

	/** @return each reference in the fields, in their order. A header without an effect has none. */
	List<WorkflowReference> references() {
		return OpenValue.allIn(valuesOfTheFields()).stream().flatMap(open -> open.references().stream()).toList();
	}

	/**
	 * @return the accepted addresses of each secret global variable that a header of a {@code request} node names, by its
	 *         name; empty when no header names one
	 */
	Map<String, Set<String>> secretVariables() {
		Map<String, Set<String>> variables = new HashMap<>();
		for (OpenValue open : OpenValue.allIn(List.copyOf(headers.values()))) {
			if (open.secretUse() instanceof SecretUse.InAHeader(Map<String, Set<String>> addresses)) {
				variables.putAll(addresses);
			}
		}
		return variables;
	}

	private List<Object> valuesOfTheFields() {
		return Arrays.asList(url, contentType, path, query, List.copyOf(headers.values()), body);
	}

	Object method() {
		return method;
	}

	/** @return the value of the field, without a value of the run */
	Object url() {
		return url;
	}

	/** @return the URL as a text of the node or as the result of a script; empty when the field has another JSON type */
	Optional<NodeUrlText> urlText() {
		return Optional.ofNullable(urlText);
	}

	boolean hasContentType() {
		return hasContentType;
	}

	Object contentType() {
		return contentType;
	}

	/**
	 * @return the value of each path parameter by name; when the URL is a text, its {@code :name} parts have the same names
	 */
	Map<String, ?> path() {
		return path;
	}

	Map<String, ?> query() {
		return query;
	}

	NodeHeaders headers() {
		return headers;
	}

	/** @return {@code true} also for the body {@code null}, which is a JSON value */
	boolean hasBody() {
		return hasBody;
	}

	Object body() {
		return body;
	}

	/**
	 * @return the value of the body for a form, which does not accept {@code null} from a reference that does not permit it.
	 *         So the target of the pagination has {@link RunValue#NULL_OF_A_REFERENCE} again, and not the start value of
	 *         the invoker.
	 */
	Object bodyOfAForm() {
		return hasNullAtTheTarget ? pageTarget().orElseThrow().with(this, RunValue.NULL_OF_A_REFERENCE).body() : body;
	}

	/**
	 * @param name the name of a field in a form body
	 * @return the field that gets an error of its value. A name that comes from the run is a value of an external system,
	 *         so the field shows only a name of the workflow and of the pagination.
	 */
	NodeField formField(String name) {
		boolean isAValue = !bodyNamesOfTheWorkflow.contains(name)
				&& pageTarget().flatMap(PageTarget::nameInTheBody).filter(name::equals).isEmpty();
		return isAValue ? NodeField.FORM_FIELD_OF_THE_RUN : NodeField.formField(name);
	}

	private static String fieldOf(String partOfTheRequest) {
		return REQUEST + "." + partOfTheRequest;
	}

	private Map<String, ?> partOf(Map<String, ?> request, String name) {
		return objectAt(request, name, fieldOf(name));
	}

	/**
	 * @param field the names from the node to the object, with a point between them
	 * @return the object with this name; empty when it is missing. An expression in its place is refused.
	 */
	@SuppressWarnings("unchecked")
	private Map<String, ?> objectAt(Map<String, ?> parent, String name, String field) {
		if (!parent.containsKey(name)) {
			return Map.of();
		}
		if (parent.get(name) instanceof Map<?, ?> object && !OpenValueReader.hasMarker(object)) {
			return (Map<String, ?>) object;
		}
		throw refusal(field);
	}

	/** @return the object with another value for each name, in the same order */
	private static Map<String, Object> withEach(Map<String, ?> object, BiFunction<String, Object, Object> values) {
		Map<String, Object> changed = new LinkedHashMap<>();
		object.forEach((name, value) -> changed.put(name, values.apply(name, value)));
		return changed;
	}

	/** @param field the names from the node to the part that the engine cannot send, with a point between them */
	private IllegalArgumentException refusal(String field) {
		return new IllegalArgumentException("The engine cannot send the field " + field + " of the node " + alias + ".");
	}

}
