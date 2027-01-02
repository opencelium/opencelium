package io.opencelium.core.workflow.legacy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptEngine;

public final class OldTemplateConverter {

	private static final String CONNECTION = "connection";

	private static final String VERSION = "version";

	/// 4.4 or later.
	private static final Pattern SUPPORTED_VERSION = Pattern
		.compile("0*(?:4\\.0*(?:[4-9]|[1-9][0-9]+)|[5-9]|[1-9][0-9]+)(?:\\.[0-9.]*)?");

	private OldTemplateConverter() {
	}

	public static boolean isOldFile(WorkflowBody body) {
		return body.fields().containsKey(CONNECTION) && !body.fields().containsKey(TemplateFileRules.FORMAT);
	}

	/// `scriptEngine` examines the code of each script. Without one, each code counts as correct here, and the upload
	/// refuses each script.
	public static OldTemplateResult convert(WorkflowBody body, Optional<ScriptEngine> scriptEngine) {
		Map<String, Object> old = body.fields();
		if (!(old.get(VERSION) instanceof String version && SUPPORTED_VERSION.matcher(version).matches())) {
			return new OldTemplateResult.UnknownVersion();
		}
		try {
			Object connection = old.get(CONNECTION);
			List<OldStep> steps = OldSteps.read(connection);
			return templateFileOf(old, steps, FieldBindings.read(connection, steps), scriptEngine);
		}
		catch (InvalidOldTemplateException refused) {
			return new OldTemplateResult.InvalidOldTemplate(refused.index());
		}
		catch (IncompleteOldTemplateException refused) {
			return new OldTemplateResult.IncompleteOldTemplate(refused.index(), refused.step());
		}
		catch (ResultTooLargeException refused) {
			return new OldTemplateResult.TooLarge();
		}
	}

	private static OldTemplateResult templateFileOf(Map<String, Object> old, List<OldStep> steps,
			FieldBindings bindings, Optional<ScriptEngine> scriptEngine) {
		ContentConversion content = new ContentConversion(bindings, new StepScopes(steps));
		List<Object> order = content.orderOf(steps);
		Map<String, Object> draft = new LinkedHashMap<>();
		draft.put(WorkflowRules.NODES, content.nodes());
		draft.put(WorkflowRules.ORDER, order);
		RefusedParts.repair(draft, content, scriptEngine);
		Map<String, Object> file = new LinkedHashMap<>();
		file.put(TemplateFileRules.FORMAT, TemplateFileRules.KNOWN_FORMAT);
		// A missing field stays missing, so that the rules of an upload name it.
		Stream.of(WorkflowRules.NAME, WorkflowRules.DESCRIPTION)
			.filter(old::containsKey)
			.forEach(field -> file.put(field, old.get(field)));
		file.put(TemplateBodyRules.CONNECTORS, content.places());
		file.put(WorkflowRules.DRAFT, draft);
		return new OldTemplateResult.Converted(new WorkflowBody(file), content.warnings());
	}

}
