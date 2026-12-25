package io.opencelium.common.transport;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.common.workflow.OrderEntry;

/**
 * The JSON form of the data of a job message: 1 JSON text in UTF-8. It is the only writer and the only reader of this
 * form, for core and for the engine. The 2 operations use streams, so that no full JSON text must be in memory.
 * <p>
 * Each object of the form has exactly its fields. A change of the form needs a new format number when a released engine
 * knows the old one, because the reader refuses a field that it does not know. An entry of the order has no field with its
 * type: its lists tell the type. The entry of a script and the entry of a node that sends a request have only the alias, so
 * the type of the node with that alias tells which of the 2 it is.
 */
public final class JobMessageForm {

	private static final String RUN = "run";

	private static final String TENANT = "tenant";

	private static final String STARTED_BY = "startedBy";

	private static final String START_BEFORE = "startBefore";

	private static final String WORKFLOW = "workflow";

	private static final String NODES = "nodes";

	private static final String TYPE = "type";

	private static final String ORDER = "order";

	private static final String ALIAS = "alias";

	private static final String THEN = "then";

	private static final String ELSE = "else";

	private static final String BODY = "body";

	private static final String BRANCHES = "branches";

	private static final String SETTINGS = "settings";

	private static final String TIME_ZONE = "timeZone";

	private static final String MAX_DURATION_SECONDS = "maxDurationSeconds";

	private static final String FULL_LOG = "fullLog";

	private static final String LIMITS = "limits";

	private static final String MAX_RESPONSE_SIZE_MB = "max-response-size-mb";

	private static final String MAX_PATH_SECONDS = "max-path-seconds";

	private static final String MAX_PATH_MEMORY_MB = "max-path-memory-mb";

	private static final String MAX_EXPRESSION_MEMORY_MB = "max-expression-memory-mb";

	private static final String MAX_EXPRESSION_SECONDS = "max-expression-seconds";

	private static final String MAX_PAGES = "max-pages";

	/**
	 * Core examined each name and each text at the save, so the reader has no limit for their length: a second limit could
	 * refuse a workflow that core accepted. The names of a job message do not stay in a table of the reader after the read,
	 * because the next job message can belong to another tenant.
	 */
	private static final JsonMapper JSON = JsonMapper
		.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder()
				.maxNameLength(Integer.MAX_VALUE)
				.maxStringLength(Integer.MAX_VALUE)
				.build())
			.disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
			.build())
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET)
		.build();

	private JobMessageForm() {
	}

	/**
	 * Writes the JSON text and leaves the stream open.
	 *
	 * @throws IOException when the stream refuses the bytes
	 */
	public static void write(JobMessage message, OutputStream json) throws IOException {
		JSON.writeValue(json, Map.of(
				RUN, message.run(),
				TENANT, message.tenant().value(),
				STARTED_BY, message.startedBy(),
				START_BEFORE, message.startBefore().toString(),
				WORKFLOW, Map.of(NODES, message.nodes(), ORDER, fieldsOfEach(message.order())),
				SETTINGS, fieldsOf(message.settings()),
				LIMITS, fieldsOf(message.limits())));
	}

	/**
	 * Reads the JSON text to its end. Each number of a node keeps each of its digits, and each object of a node keeps the
	 * order of its keys.
	 *
	 * @return the job message; nothing when the text is not exactly 1 job message in this form, also when it has a field
	 *         that the form does not have
	 * @throws IOException when the stream gives no more bytes because of an error
	 */
	public static Optional<JobMessage> read(InputStream json) throws IOException {
		try {
			return Optional.of(messageOf(JSON.readValue(json, Object.class)));
		}
		catch (JsonProcessingException | IllegalArgumentException | DateTimeException anotherForm) {
			return Optional.empty();
		}
	}

	private static List<Map<String, Object>> fieldsOfEach(List<OrderEntry> order) {
		return order.stream().map(JobMessageForm::fieldsOf).toList();
	}

	private static Map<String, Object> fieldsOf(OrderEntry entry) {
		return switch (entry) {
			case OrderEntry.Step _, OrderEntry.Script _ -> Map.of(ALIAS, entry.alias());
			case OrderEntry.If decision -> Map.of(ALIAS, decision.alias(), THEN, fieldsOfEach(decision.then()), ELSE,
					fieldsOfEach(decision.otherwise()));
			case OrderEntry.Loop loop -> Map.of(ALIAS, loop.alias(), BODY, fieldsOfEach(loop.body()));
			case OrderEntry.Parallel parallel -> Map.of(ALIAS, parallel.alias(), BRANCHES,
					parallel.branches().stream().map(JobMessageForm::fieldsOfEach).toList());
		};
	}

	private static Map<String, Object> fieldsOf(RunSettings settings) {
		return Map.of(
				TIME_ZONE, settings.timeZone(),
				MAX_DURATION_SECONDS, settings.maxDurationSeconds(),
				FULL_LOG, settings.fullLog());
	}

	private static Map<String, Object> fieldsOf(RunLimits limits) {
		return Map.of(
				MAX_RESPONSE_SIZE_MB, limits.maxResponseSizeMb(),
				MAX_PATH_SECONDS, limits.maxPathSeconds(),
				MAX_PATH_MEMORY_MB, limits.maxPathMemoryMb(),
				MAX_EXPRESSION_MEMORY_MB, limits.maxExpressionMemoryMb(),
				MAX_EXPRESSION_SECONDS, limits.maxExpressionSeconds(),
				MAX_PAGES, limits.maxPages());
	}

	private static JobMessage messageOf(Object value) {
		Map<?, ?> fields = object(value,
				Set.of(RUN, TENANT, STARTED_BY, START_BEFORE, WORKFLOW, SETTINGS, LIMITS));
		Map<?, ?> workflow = object(fields.get(WORKFLOW), Set.of(NODES, ORDER));
		Map<String, Object> nodes = nodesOf(valueOf(workflow, NODES, Map.class));
		return new JobMessage(text(fields, RUN), TenantId.of(text(fields, TENANT)), text(fields, STARTED_BY),
				Instant.parse(text(fields, START_BEFORE)), nodes, entriesOf(workflow.get(ORDER), nodes),
				settingsOf(fields.get(SETTINGS)), limitsOf(fields.get(LIMITS)));
	}

	private static Map<String, Object> nodesOf(Map<?, ?> nodes) {
		Map<String, Object> byAlias = new LinkedHashMap<>();
		nodes.forEach((alias, node) -> byAlias.put((String) alias, node));
		return byAlias;
	}

	private static List<OrderEntry> entriesOf(Object value, Map<String, Object> nodes) {
		return list(value).stream().map(entry -> entryOf(entry, nodes)).toList();
	}

	private static OrderEntry entryOf(Object value, Map<String, Object> nodes) {
		if (!(value instanceof Map<?, ?> entry)) {
			throw anotherForm();
		}
		Set<?> fields = entry.keySet();
		if (fields.equals(Set.of(ALIAS))) {
			String alias = text(entry, ALIAS);
			return isScript(nodes.get(alias)) ? new OrderEntry.Script(alias) : new OrderEntry.Step(alias);
		}
		if (fields.equals(Set.of(ALIAS, THEN, ELSE))) {
			return new OrderEntry.If(text(entry, ALIAS), entriesOf(entry.get(THEN), nodes),
					entriesOf(entry.get(ELSE), nodes));
		}
		if (fields.equals(Set.of(ALIAS, BODY))) {
			return new OrderEntry.Loop(text(entry, ALIAS), entriesOf(entry.get(BODY), nodes));
		}
		if (fields.equals(Set.of(ALIAS, BRANCHES))) {
			return new OrderEntry.Parallel(text(entry, ALIAS),
					list(entry.get(BRANCHES)).stream().map(branch -> entriesOf(branch, nodes)).toList());
		}
		throw anotherForm();
	}

	/**
	 * The form gives no rule for a node, so a node without a correct type is no other form of the job message.
	 *
	 * @param node the node of an entry; {@code null} when no node has the alias
	 */
	private static boolean isScript(Object node) {
		return node instanceof Map<?, ?> fields && fields.get(TYPE) instanceof String type
				&& NodeType.of(type).filter(NodeType.SCRIPT::equals).isPresent();
	}

	private static RunSettings settingsOf(Object value) {
		Map<?, ?> settings = object(value, Set.of(TIME_ZONE, MAX_DURATION_SECONDS, FULL_LOG));
		return new RunSettings(text(settings, TIME_ZONE), wholeNumber(settings, MAX_DURATION_SECONDS),
				valueOf(settings, FULL_LOG, Boolean.class));
	}

	private static RunLimits limitsOf(Object value) {
		Map<?, ?> limits = object(value, Set.of(MAX_RESPONSE_SIZE_MB, MAX_PATH_SECONDS, MAX_PATH_MEMORY_MB,
				MAX_EXPRESSION_MEMORY_MB, MAX_EXPRESSION_SECONDS, MAX_PAGES));
		return new RunLimits(valueOf(limits, MAX_RESPONSE_SIZE_MB, Integer.class),
				valueOf(limits, MAX_PATH_SECONDS, Integer.class),
				valueOf(limits, MAX_PATH_MEMORY_MB, Integer.class),
				valueOf(limits, MAX_EXPRESSION_MEMORY_MB, Integer.class),
				valueOf(limits, MAX_EXPRESSION_SECONDS, Integer.class),
				valueOf(limits, MAX_PAGES, Integer.class));
	}

	/** An object that has each of the fields and no other field. */
	private static Map<?, ?> object(Object value, Set<String> fields) {
		if (value instanceof Map<?, ?> object && object.keySet().equals(fields)) {
			return object;
		}
		throw anotherForm();
	}

	private static List<?> list(Object value) {
		if (value instanceof List<?> list) {
			return list;
		}
		throw anotherForm();
	}

	private static String text(Map<?, ?> object, String field) {
		return valueOf(object, field, String.class);
	}

	/** The reader gives a small whole number as an {@link Integer} and a larger one as a {@link Long}. */
	private static long wholeNumber(Map<?, ?> object, String field) {
		return object.get(field) instanceof Integer small ? small : valueOf(object, field, Long.class);
	}

	private static <T> T valueOf(Map<?, ?> object, String field, Class<T> type) {
		Object value = object.get(field);
		if (type.isInstance(value)) {
			return type.cast(value);
		}
		throw anotherForm();
	}

	/** Without the value, because it is data of a customer. */
	private static IllegalArgumentException anotherForm() {
		return new IllegalArgumentException("The JSON text does not have the form of a job message.");
	}

}
