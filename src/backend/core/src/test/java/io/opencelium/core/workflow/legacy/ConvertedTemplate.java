package io.opencelium.core.workflow.legacy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fake.FakeScriptEngine;
import io.opencelium.core.workflow.rules.Finding;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;

import static org.assertj.core.api.Assertions.assertThat;

record ConvertedTemplate(WorkflowBody body, List<CheckResponse.Entry> warnings) {

	static final Optional<ScriptEngine> EACH_CODE_CORRECT = Optional
		.of(FakeScriptEngine.thatGives(new ScriptCheck.Correct()));

	static ConvertedTemplate of(ObjectNode oldFile) {
		OldTemplateResult result = OldTemplateConverter.convert(bodyOf(oldFile));
		assertThat(result).as("the result of the conversion").isInstanceOf(OldTemplateResult.Converted.class);
		OldTemplateResult.Converted converted = (OldTemplateResult.Converted) result;
		assertThat(TemplateFileRules.examine(converted.body(), EACH_CODE_CORRECT).errors())
			.as("the errors of the converted file")
			.extracting(Finding::path, Finding::code)
			.isEmpty();
		return new ConvertedTemplate(converted.body(), converted.warnings());
	}

	static WorkflowBody bodyOf(ObjectNode file) {
		return WorkflowBody.parse(file.toString().getBytes(StandardCharsets.UTF_8)).orElseThrow();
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

	List<String> aliasesOf(String nodeType) {
		return nodes().keySet().stream().filter(alias -> nodeType.equals(typeOf(alias))).toList();
	}

	List<?> order() {
		return (List<?>) draft().get("order");
	}

	List<Object> orderWithoutScripts() {
		return withoutScripts(order());
	}

	Map<String, String> stopScripts() {
		Map<String, String> codes = new LinkedHashMap<>();
		nodes().keySet().forEach(alias -> {
			String pointer = "/draft/nodes/" + alias;
			switch (typeOf(alias)) {
				case "script" -> codes.put(pointer, (String) node(alias).get("code"));
				case "if" -> codes.put(pointer + "/condition", codeIn(node(alias).get("condition")));
				case "loop" -> codes.put(pointer + "/items", codeIn(node(alias).get("items")));
				default -> {
				}
			}
		});
		return codes;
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

	private static String codeIn(Object field) {
		return (String) objectOf(objectOf(field).get("$oc_script")).get("code");
	}

}
