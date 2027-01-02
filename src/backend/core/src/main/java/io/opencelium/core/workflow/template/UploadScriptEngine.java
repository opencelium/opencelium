package io.opencelium.core.workflow.template;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;

/// The script engine for 1 upload of an old template file, which examines its draft many times: it examines each code 1
/// time with its input names. 1 object is for 1 request.
final class UploadScriptEngine implements ScriptEngine {

	private final ScriptEngine scriptEngine;

	/// By the code, then by the names of the inputs. Keys with an order keep a map fast when many of them have 1 hash
	/// code, which a file can cause; a set of names has no order.
	private final Map<String, Map<String, ScriptCheck>> results = new HashMap<>();

	/// The one of the first check. Each examination brings a new budget, but its limit is for the full upload.
	private @Nullable WaitBudget waitOfTheUpload;

	UploadScriptEngine(ScriptEngine scriptEngine) {
		this.scriptEngine = scriptEngine;
	}

	@Override
	public ScriptCheck check(String code, List<InputName> inputs, WaitBudget wait) {
		if (waitOfTheUpload == null) {
			waitOfTheUpload = wait;
		}
		WaitBudget budget = waitOfTheUpload;
		String names = inputs.stream().map(InputName::text).sorted().collect(Collectors.joining(","));
		return results.computeIfAbsent(code, _ -> new HashMap<>())
			.computeIfAbsent(names, _ -> scriptEngine.check(code, inputs, budget));
	}

}
