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

	static final String BODY = "body";

	private final String alias;

	private final boolean operation;

	private final boolean divided;

	private final Placeholders placeholders;

	private final NodePagination pagination;

	private final Object method;

	private final Object url;

	private final NodeUrlText urlText;

	private final boolean hasContentType;

	private final Object contentType;

	private final Set<String> partsOfTheWorkflow;

	private final Set<String> bodyNamesOfTheWorkflow;

	private final Map<String, ?> path;

	private final Map<String, ?> query;

	private final NodeHeaders headers;

	private final boolean hasBody;

	private final Object body;

	private final boolean hasNullAtTheTarget;

	NodeFields(NodeInput input) {
		alias = input.alias();
		Map<String, ?> node = input.node();
		operation = isAnOperation(node.get(TYPE));
		divided = input.split() != null;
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
		// NodeHeaders comes first: a header that the HTTP client writes itself has no effect, so a reference to a
		// secret in it must give no error and no address.
		headers = new NodeHeaders(partOf(request, HEADER)).withEach((name, value) -> reader.read(value,
				NodeField.header(name), () -> refusal(fieldOf(HEADER))));
		// Not a check for null, because null is a correct JSON body.
		hasBody = request.containsKey(BODY);
		body = reader.read(request.get(BODY), NodeField.BODY, () -> refusal(fieldOf(BODY)));
		bodyNamesOfTheWorkflow = !(body instanceof Map<?, ?> object) ? Set.of()
				: setOf(object.keySet().stream().map(String.class::cast));
		hasNullAtTheTarget = false;
	}

	private NodeFields(NodeFields other, NodeUrlText urlText, Object contentType, Map<String, ?> path,
			Map<String, ?> query, NodeHeaders headers, boolean hasBody, Object body, boolean hasNullAtTheTarget) {
		alias = other.alias;
		operation = other.operation;
		divided = other.divided;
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

	private Object withoutAnExpression(Map<String, ?> node, String name, NodeField field, OpenValueReader reader) {
		Object value = reader.read(node.get(name), field, () -> refusal(name));
		if (value instanceof OpenValue.OfExpression) {
			throw refusal(name);
		}
		return value;
	}

	boolean areOfAnOperation() {
		return operation;
	}

	boolean isDivided() {
		return divided;
	}

	Optional<NodePagination> pagination() {
		return Optional.ofNullable(pagination);
	}

	Optional<PageTarget> pageTarget() {
		return pagination().flatMap(NodePagination::target);
	}

	NodeFields withUrl(NodeUrlText changed) {
		return new NodeFields(this, changed, contentType, path, query, headers, hasBody, body, hasNullAtTheTarget);
	}

	NodeFields withQuery(Map<String, ?> changed) {
		return new NodeFields(this, urlText, contentType, path, changed, headers, hasBody, body, hasNullAtTheTarget);
	}

	NodeFields withHeaders(NodeHeaders changed) {
		return new NodeFields(this, urlText, contentType, path, query, changed, hasBody, body, hasNullAtTheTarget);
	}

	NodeFields withBody(Object changed) {
		return new NodeFields(this, urlText, contentType, path, query, headers, true, changed, hasNullAtTheTarget);
	}

	NodeFields withNullAtTheTarget() {
		return new NodeFields(this, urlText, contentType, path, query, headers, hasBody, body, true);
	}

	/** Without the URL, which {@link NodeUrl#filled} fills. */
	NodeFields filledWith(NodeTexts texts) {
		UnaryOperator<Object> filled = texts::givenAtEachDepth;
		return new NodeFields(this, urlText, filled.apply(contentType), withEach(path, (_, value) -> filled.apply(value)),
				withEach(query, (_, value) -> filled.apply(value)),
				headers.withEach((_, value) -> filled.apply(value)), hasBody, filled.apply(body), hasNullAtTheTarget);
	}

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

	private Object jsonOf(Object value) {
		return RunValue.jsonOf(value, placeholders::withoutEscapes);
	}

	Placeholders placeholders() {
		return placeholders;
	}

	/**
	 * Only the items of the values that the request needs, because the node must not need an authentication step for
	 * another one. A {@code contentType} beside a header {@code Content-Type} counts: it gives the format of the body.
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

	boolean areOpen() {
		return OpenValue.isIn(valuesOfTheFields());
	}

	/** In the order of the fields, which is the same in each process of a run. */
	List<OpenValue> openValues() {
		return OpenValue.allIn(valuesOfTheFields());
	}

	List<WorkflowReference> references() {
		return openValues().stream().flatMap(open -> open.references().stream()).toList();
	}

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

	Object url() {
		return url;
	}

	Optional<NodeUrlText> urlText() {
		return Optional.ofNullable(urlText);
	}

	boolean hasContentType() {
		return hasContentType;
	}

	Object contentType() {
		return contentType;
	}

	Map<String, ?> path() {
		return path;
	}

	Map<String, ?> query() {
		return query;
	}

	NodeHeaders headers() {
		return headers;
	}

	boolean hasBody() {
		return hasBody;
	}

	Object body() {
		return body;
	}

	/**
	 * A form does not accept the {@code null} of a reference that does not permit it. The target can have the start
	 * value of the invoker in its place, so it gets the {@code null} back here for the error of its field.
	 */
	Object bodyOfAForm() {
		return hasNullAtTheTarget ? pageTarget().orElseThrow().with(this, RunValue.NULL_OF_A_REFERENCE).body() : body;
	}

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

	private static Map<String, Object> withEach(Map<String, ?> object, BiFunction<String, Object, Object> values) {
		Map<String, Object> changed = new LinkedHashMap<>();
		object.forEach((name, value) -> changed.put(name, values.apply(name, value)));
		return changed;
	}

	/** Only the name of the field: a value of the node can be a credential. */
	private IllegalArgumentException refusal(String field) {
		return new IllegalArgumentException("The engine cannot send the field " + field + " of the node " + alias + ".");
	}

}
