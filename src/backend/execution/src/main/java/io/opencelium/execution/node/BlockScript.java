package io.opencelium.execution.node;

import java.util.List;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.script.ScriptForm;

record BlockScript(String alias, String path, OpenValue.OfScript script, CalculationLimits limits) {

	static BlockScript in(NodeInput node, String name, NodeField field) {
		Supplier<IllegalArgumentException> refusal = () -> new IllegalArgumentException(
				"The engine cannot run the " + field.name() + " of the node " + node.alias() + " as a script.");
		OpenValueReader reader = new OpenValueReader(node.secretVariables(), false);
		if (!(reader.read(node.node().get(name), field, refusal) instanceof OpenValue.OfScript script)) {
			throw refusal.get();
		}
		return new BlockScript(node.alias(), node.path(), script, node.calculationLimits());
	}

	List<WorkflowReference> references() {
		return script.references();
	}

	NodeField place() {
		return script.place().inside(ScriptForm.KEY).asField();
	}

}
