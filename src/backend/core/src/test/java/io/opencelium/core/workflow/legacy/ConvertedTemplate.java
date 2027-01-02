package io.opencelium.core.workflow.legacy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.core.variables.facts.VariableFacts;
import io.opencelium.core.workflow.rules.Finding;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// `removedParts` are the warnings that the converter gives itself.
record ConvertedTemplate(WorkflowBody body, List<CheckResponse.Entry> removedParts) {

	private static final AdminSettings NO_LIMITS = new AdminSettings(null, Integer.MAX_VALUE, Integer.MAX_VALUE);

	private static final VariableFacts USABLE = new VariableFacts(true, true, false, Set.of());

	private static final JsonMapper JSON = JsonMapper.builder().build();

	static final Optional<ScriptEngine> EACH_CODE_CORRECT = Optional
		.of(FakeScriptEngine.thatGives(new ScriptCheck.Correct()));

	static ConvertedTemplate of(ObjectNode oldFile) {
		return of(oldFile.toString());
	}

	static ConvertedTemplate of(String oldFile) {
		return of(OldTemplateConverter.convert(bodyOf(oldFile), EACH_CODE_CORRECT), EACH_CODE_CORRECT);
	}

	static ConvertedTemplate of(ObjectNode oldFile, Optional<ScriptEngine> scriptEngine) {
		return of(oldFile.toString(), scriptEngine);
	}

	static ConvertedTemplate of(String oldFile, Optional<ScriptEngine> scriptEngine) {
		return of(OldTemplateConverter.convert(bodyOf(oldFile), scriptEngine), scriptEngine);
	}

	private static ConvertedTemplate of(OldTemplateResult result, Optional<ScriptEngine> scriptEngine) {
		assertThat(result).as("the result of the conversion").isInstanceOf(OldTemplateResult.Converted.class);
		OldTemplateResult.Converted converted = (OldTemplateResult.Converted) result;
		assertThat(TemplateFileRules.examine(converted.body(), scriptEngine).errors())
			.as("the errors of the converted file")
			.extracting(Finding::path, Finding::code)
			.isEmpty();
		return new ConvertedTemplate(converted.body(), converted.warnings());
	}

	static WorkflowBody bodyOf(ObjectNode file) {
		return bodyOf(file.toString());
	}

	static WorkflowBody bodyOf(String file) {
		return WorkflowBody.parse(file.getBytes(StandardCharsets.UTF_8)).orElseThrow();
	}

	Map<String, Object> connectors() {
		return objectOf(body.fields().get("connectors"));
	}

	Map<String, Object> draft() {
		return objectOf(body.fields().get("draft"));
	}

	Map<String, Object> node(String alias) {
		assertThat(nodes()).as("the nodes").containsKey(alias);
		return objectOf(nodes().get(alias));
	}

	Map<String, Object> requestOf(String alias) {
		assertThat(node(alias)).as("the node %s", alias).containsKey("request");
		return objectOf(node(alias).get("request"));
	}

	Map<String, Object> fieldsOfTheBody(String alias) {
		return objectOf(requestOf(alias).get("body"));
	}

	List<String> aliasesOf(String nodeType) {
		return nodes().keySet().stream().filter(alias -> nodeType.equals(typeOf(alias))).toList();
	}

	List<?> order() {
		return (List<?>) draft().get("order");
	}

	List<Object> orderWithoutScripts() {
		return withoutScripts(order());
	}

	/// The code of each script by its JSON Pointer. Each script must be a stop script.
	Map<String, String> stopScripts() {
		Map<String, String> codes = new LinkedHashMap<>();
		scripts().forEach((pointer, script) -> codes.put(pointer, (String) script.get("code")));
		assertThat(codes.values()).as("the codes of the scripts")
			.allSatisfy(code -> assertThat(code.substring(code.lastIndexOf('\n') + 1)).as("the last line")
				.startsWith("throw new Error('Not converted: "));
		return codes;
	}

	Map<String, Map<String, Object>> scripts() {
		Map<String, Map<String, Object>> scripts = new LinkedHashMap<>();
		nodes().forEach((alias, node) -> {
			String pointer = "/draft/nodes/" + alias;
			if ("script".equals(typeOf(alias))) {
				scripts.put(pointer, objectOf(node));
			}
			else {
				addScripts(pointer, node, scripts);
			}
		});
		return scripts;
	}

	/// The values of the inputs of the script in the items of a LOOP, without the names, which are free.
	Collection<Object> inputsOfTheItems(String alias) {
		Map<String, Object> script = scripts().get("/draft/nodes/" + alias + "/items");
		assertThat(script).as("the script in the items of %s", alias).containsKey("inputs");
		return objectOf(script.get("inputs")).values();
	}

	List<CheckResponse.Entry> warnings() {
		return Stream.concat(removedParts.stream(), openPlaces().stream()).toList();
	}

	/// The open places that a read of a workflow with this draft names. Each connector and each global variable counts as
	/// usable.
	List<CheckResponse.Entry> openPlaces() {
		return WorkflowRules
			.warningsOf(new WorkflowBody(Map.of("draft", draft())), NO_LIMITS, UnaryOperator.identity(),
					UnaryOperator.identity(), (pathsByName, _) -> pathsByName.keySet()
						.stream()
						.collect(Collectors.toMap(Function.identity(), _ -> USABLE)))
			.toResponse()
			.warnings()
			.stream()
			.filter(warning -> "stop-script".equals(warning.code()))
			.toList();
	}

	List<Map<String, Object>> openPlacesInAResponse() {
		return openPlaces().stream()
			.map(warning -> WorkflowRequests.fieldsOf(JSON.writeValueAsString(warning)))
			.toList();
	}

	Map<String, String> causes() {
		return openPlaces().stream().collect(Collectors.toMap(CheckResponse.Entry::path, CheckResponse.Entry::cause));
	}

	List<Tuple> warningTuples() {
		return warnings().stream().map(warning -> tuple(warning.alias(), warning.path(), warning.code())).toList();
	}

	/// Each text that the upload gives to a person or to the database: the converted file and the warnings.
	String eachText() {
		return body.fields() + warnings().stream()
			.map(warning -> warning.alias() + " " + warning.path() + " " + warning.message())
			.collect(Collectors.joining(" ", " ", ""));
	}

	static String aliasOf(Object entry) {
		return (String) objectOf(entry).get("alias");
	}

	@SuppressWarnings("unchecked")
	static Map<String, Object> objectOf(Object value) {
		assertThat(value).isInstanceOf(Map.class);
		return (Map<String, Object>) value;
	}

	private Map<String, Object> nodes() {
		return objectOf(draft().get("nodes"));
	}

	private String typeOf(String alias) {
		return (String) node(alias).get("type");
	}

	private List<Object> withoutScripts(List<?> order) {
		List<Object> kept = new ArrayList<>();
		for (Object entry : order) {
			if (!"script".equals(typeOf(aliasOf(entry)))) {
				Map<String, Object> copy = new LinkedHashMap<>();
				objectOf(entry).forEach((field, value) -> copy.put(field,
						value instanceof List<?> inner ? withoutScripts(inner) : value));
				kept.add(copy);
			}
		}
		return kept;
	}

	private static void addScripts(String pointer, Object value, Map<String, Map<String, Object>> scripts) {
		switch (value) {
			case Map<?, ?> script when script.containsKey("$oc_script") ->
				scripts.put(pointer, objectOf(script.get("$oc_script")));
			case Map<?, ?> object -> object.forEach((key, child) -> addScripts(pointer + "/" + key, child, scripts));
			case List<?> list ->
				IntStream.range(0, list.size()).forEach(i -> addScripts(pointer + "/" + i, list.get(i), scripts));
			case null, default -> {
			}
		}
	}

}
