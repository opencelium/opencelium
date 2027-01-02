package io.opencelium.common.transport;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.common.workflow.OrderEntry;

/**
 * The names of the components of the connector, invoker, global variable, proxy and start data records are fields of this
 * form. The reader refuses an unknown field, so each change needs a new {@link JobMessageParts#FORMAT} when a released
 * engine knows the old one.
 */
public final class JobMessageForm {

	/** For the limit of the data of a run: each address, each value and each secret needs more memory than its text. */
	public static final long EXTRA_BYTES_IN_MEMORY = 100;

	private static final String NODES = "nodes";

	private static final String TYPE = "type";

	private static final String ORDER = "order";

	private static final String ALIAS = "alias";

	private static final String THEN = "then";

	private static final String ELSE = "else";

	private static final String BODY = "body";

	private static final String BRANCHES = "branches";

	private static final String TIME_ZONE = "timeZone";

	private static final String MAX_DURATION_SECONDS = "maxDurationSeconds";

	private static final String FULL_LOG = "fullLog";

	private static final String MAX_RESPONSE_SIZE_MB = "max-response-size-mb";

	private static final String MAX_PATH_SECONDS = "max-path-seconds";

	private static final String MAX_PATH_MEMORY_MB = "max-path-memory-mb";

	private static final String MAX_EXPRESSION_MEMORY_MB = "max-expression-memory-mb";

	private static final String MAX_EXPRESSION_SECONDS = "max-expression-seconds";

	private static final String MAX_PAGES = "max-pages";

	private static final String MAX_SCRIPT_SECONDS = "max-script-seconds";

	private static final String MAX_SCRIPT_MEMORY_MB = "max-script-memory-mb";

	private static final String MAX_DOWNTIME_HOURS = "max-downtime-hours";

	private static final String MAX_CRASHES = "max-crashes";

	/**
	 * Without a limit for a name, a text and a number: core examined them at the save, and a second limit could refuse
	 * a correct workflow. Keeps no names after the read, because the next job message can belong to another tenant.
	 */
	private static final JsonMapper JSON = JsonMapper
		.builder(JsonFactory.builder()
			.streamReadConstraints(StreamReadConstraints.builder()
				.maxNameLength(Integer.MAX_VALUE)
				.maxStringLength(Integer.MAX_VALUE)
				.maxNumberLength(Integer.MAX_VALUE)
				.build())
			.disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
			.build())
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
		.enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
		.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
		.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
		.withCoercionConfig(LogicalType.Textual, text -> text.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
			.setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
			.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
		.defaultSetterInfo(JsonSetter.Value.forContentNulls(Nulls.FAIL))
		.addMixIn(Field.class, WithDefaultValue.class)
		.addMixIn(Parameter.class, WithDefaultValue.class)
		.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET)
		.build();

	private JobMessageForm() {
	}

	public static void write(JobMessage message, OutputStream json) throws IOException {
		JSON.writeValue(json, new Parts(message.run(), message.tenant().value(), message.startedBy(),
				message.startBefore().toString(),
				Map.of(NODES, message.nodes(), ORDER, fieldsOfEach(message.order())), message.connectors(),
				message.operations(), message.globalVariables(), message.globalProxy(), fieldsOf(message.settings()),
				fieldsOf(message.limits()), message.startData()));
	}

	public static long sizeOf(ConnectorData connector, Collection<Operation> operations) {
		return bytesOf(List.of(connector, operations));
	}

	public static long sizeOf(GlobalVariableData variable) {
		return bytesOf(variable);
	}

	private static long bytesOf(Object part) {
		var count = new LimitedOutputStream(OutputStream.nullOutputStream(), Long.MAX_VALUE);
		try {
			JSON.writeValue(count, part);
		}
		catch (IOException failure) {
			// No cause: the text of the exception can hold a value of a connector or of a global variable.
			throw new IllegalStateException("A part of the data of a run cannot be written as JSON.");
		}
		return count.size();
	}

	public static Optional<JobMessage> read(InputStream json) throws IOException {
		try {
			return Optional.ofNullable(JSON.readValue(json, Parts.class)).map(JobMessageForm::messageOf);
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
				MAX_PAGES, limits.maxPages(),
				MAX_SCRIPT_SECONDS, limits.maxScriptSeconds(),
				MAX_SCRIPT_MEMORY_MB, limits.maxScriptMemoryMb(),
				MAX_DOWNTIME_HOURS, limits.maxDowntimeHours(),
				MAX_CRASHES, limits.maxCrashes());
	}

	private static JobMessage messageOf(Parts parts) {
		Map<?, ?> workflow = object(parts.workflow(), Set.of(NODES, ORDER));
		Map<String, Object> nodes = nodesOf(valueOf(workflow, NODES, Map.class));
		return new JobMessage(parts.run(), TenantId.of(parts.tenant()), parts.startedBy(),
				Instant.parse(parts.startBefore()), nodes, entriesOf(workflow.get(ORDER), nodes), parts.connectors(),
				parts.operations(), parts.globalVariables(), parts.globalProxy(), settingsOf(parts.settings()),
				limitsOf(parts.limits()), parts.startData());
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
				MAX_EXPRESSION_MEMORY_MB, MAX_EXPRESSION_SECONDS, MAX_PAGES, MAX_SCRIPT_SECONDS, MAX_SCRIPT_MEMORY_MB,
				MAX_DOWNTIME_HOURS, MAX_CRASHES));
		return new RunLimits(valueOf(limits, MAX_RESPONSE_SIZE_MB, Integer.class),
				valueOf(limits, MAX_PATH_SECONDS, Integer.class),
				valueOf(limits, MAX_PATH_MEMORY_MB, Integer.class),
				valueOf(limits, MAX_EXPRESSION_MEMORY_MB, Integer.class),
				valueOf(limits, MAX_EXPRESSION_SECONDS, Integer.class),
				valueOf(limits, MAX_PAGES, Integer.class),
				valueOf(limits, MAX_SCRIPT_SECONDS, Integer.class),
				valueOf(limits, MAX_SCRIPT_MEMORY_MB, Integer.class),
				valueOf(limits, MAX_DOWNTIME_HOURS, Integer.class),
				valueOf(limits, MAX_CRASHES, Integer.class));
	}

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

	/** Jackson gives a small whole number as an {@link Integer} and a larger one as a {@link Long}. */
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

	/**
	 * Records for the connectors and the operations, because a map for each of their many small objects needs
	 * approximately 9 times the memory of the text.
	 */
	private record Parts(String run, String tenant, String startedBy, String startBefore, Object workflow,
			Map<String, ConnectorData> connectors, Map<String, Operation> operations,
			Map<String, GlobalVariableData> globalVariables, ProxyData globalProxy, Object settings, Object limits,
			@Nullable RunStartData startData) {

		private Parts {
			// Refuses null, but not for the global proxy and the start data, which a run can be without.
			List.of(run, tenant, startedBy, startBefore, workflow, connectors, operations, globalVariables, settings,
					limits);
		}

		/** Without a value: a value of a node can be a credential. */
		@Override
		public String toString() {
			return "Parts[]";
		}

	}

	private interface WithDefaultValue {

		@JsonDeserialize(using = DefaultValueReader.class)
		Object value();

	}

	/**
	 * Reads a whole number as a decimal too, because the invoker model has no other type for the number of a default
	 * value.
	 */
	private static final class DefaultValueReader extends JsonDeserializer<Object> {

		@Override
		public Object deserialize(JsonParser parser, DeserializationContext context) throws IOException {
			return switch (parser.currentToken()) {
				case VALUE_NUMBER_INT, VALUE_NUMBER_FLOAT -> parser.getDecimalValue();
				case VALUE_TRUE, VALUE_FALSE -> parser.getBooleanValue();
				case VALUE_STRING -> parser.getText();
				default -> context.handleUnexpectedToken(Object.class, parser);
			};
		}

	}

}
