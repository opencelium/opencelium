package io.opencelium.execution.engine.intake;

import java.util.Map;

import io.opencelium.common.transport.RunLimits;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.path.PathLimits;

/** Gives the action of a node its data with the limits of 1 run. */
final class NodeInputs {

	private final PathLimits pathLimits;

	private final CalculationLimits calculationLimits;

	NodeInputs(RunLimits limits) {
		this.pathLimits = new PathLimits(limits.maxResponseSizeMb(), limits.maxPathSeconds(), limits.maxPathMemoryMb());
		this.calculationLimits = new CalculationLimits(limits.maxExpressionMemoryMb(), limits.maxExpressionSeconds());
	}

	/** @return the limits of the run for each path that the engine evaluates */
	PathLimits pathLimits() {
		return pathLimits;
	}

	/**
	 * The engine does not use the global variables of the run yet, so none of them is secret here.
	 *
	 * @param node a {@code request} node
	 */
	NodeInput ofRequest(WorkflowNode node) {
		return new NodeInput(node.alias(), node.path(), node.fields(), pathLimits, calculationLimits, Map.of());
	}

}
