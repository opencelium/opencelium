package io.opencelium.execution.node;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.Pauses;
import io.opencelium.execution.script.ScriptOutcome;
import io.opencelium.execution.script.ScriptRunner;

/** Executes the script nodes of 1 run: it fills the inputs of a node and runs its script with them. */
public final class ScriptNodeAction {

	/** A script node has no connector, so a placeholder of an item is only a text. */
	private static final Placeholders NO_PLACEHOLDERS = new Placeholders(Set.of());

	private final Calculation calculation;

	private final ScriptRunner scripts;

	/**
	 * @param calculation calculates the expressions in the inputs
	 * @param scripts     runs the scripts of the run
	 */
	public ScriptNodeAction(Calculation calculation, ScriptRunner scripts) {
		this.calculation = calculation;
		this.scripts = scripts;
	}

	/**
	 * Reads the texts of a script node 1 time for all its executions.
	 *
	 * @param node the data of a script node whose inputs and code have no mistake
	 * @throws IllegalArgumentException when the engine cannot run the node. A save refuses such a node, and the message
	 *                                  shows no value of it.
	 */
	public PreparedScriptNode prepare(NodeInput node) {
		Supplier<IllegalArgumentException> refusal = () -> new IllegalArgumentException(
				"The engine cannot run the script of the node " + node.alias() + ".");
		if (!(node.node().get(PlacedScript.CODE) instanceof String code)) {
			throw refusal.get();
		}
		Map<String, Object> inputs = new LinkedHashMap<>();
		if (node.node().get(PlacedScript.INPUTS) instanceof Map<?, ?> ofTheWorkflow) {
			OpenValueReader reader = new OpenValueReader(node.secretVariables(), false);
			((Map<?, ?>) reader.read(ofTheWorkflow, NodeField.INPUTS, refusal))
				.forEach((name, value) -> inputs.put((String) name, value));
		}
		return new PreparedScriptNode(node.alias(), node.path(), code, inputs, node.calculationLimits());
	}

	/**
	 * Fills the inputs of the node and runs its script 1 time. The script does not start when an input is incorrect.
	 *
	 * @param node   the node after its preparation
	 * @param round  the current rounds of the LOOPs around the node, from the outer LOOP to the inner LOOP; empty for a node
	 *               outside a LOOP
	 * @param values the values that the node reads
	 * @return the value of the script, or the errors of all incorrect inputs together, or the error of the script
	 */
	public ScriptNodeResult execute(PreparedScriptNode node, List<Integer> round, RunValues values) {
		NodeErrors errors = new NodeErrors(node.alias(), node.path(), round);
		Map<String, Object> inputs = filled(node, values, errors);
		if (errors.isEmpty()) {
			switch (scripts.run(node.code(), inputs)) {
				case ScriptOutcome.Returned(String json) -> {
					return new ScriptNodeResult.Done(json);
				}
				case ScriptOutcome.Failed _ -> errors.scriptWithoutAValue();
				case ScriptOutcome.WrongResult _, ScriptOutcome.AboveLimit _ -> throw new UnsupportedOperationException();
			}
		}
		return new IncorrectNode(errors.list());
	}

	/** @return the JSON value of each input by its name, for the script; not complete when the node has an error */
	private Map<String, Object> filled(PreparedScriptNode node, RunValues values, NodeErrors errors) {
		RunFill run = new RunFill(node.alias(), values, calculation, node.limits(), Set.of());
		NodeTexts texts = NodeTexts.ofAFill(NO_PLACEHOLDERS, run, errors);
		Pauses pauses = new Pauses();
		Map<String, Object> inputs = new LinkedHashMap<>();
		node.inputs().forEach((name, input) -> inputs.put(name,
				JsonCopy.of(input, part -> part instanceof OpenValue open && !errors.areComplete()
						? givenFor(open, texts, errors, pauses) : part)));
		return inputs;
	}

	/**
	 * Gives the value of the run for 1 place in an input. The path of an error ends at this place, because the names in the
	 * value are from an external system, and each reader of the run sees the path.
	 *
	 * @return the JSON value; the open value itself when the run has no value for it
	 */
	private static Object givenFor(OpenValue open, NodeTexts texts, NodeErrors errors, Pauses pauses) {
		Object json = RunValue.jsonOf(texts.givenInJson(open), UnaryOperator.identity());
		if (hasTooManyDigits(json, pauses)) {
			errors.tooManyDigits(open.place().asField());
		}
		return json;
	}

	/** A number with a large exponent has a text of gigabytes, and a script gets a large number as a text. */
	private static boolean hasTooManyDigits(Object json, Pauses pauses) {
		for (Object leaf : JsonLeaves.of(json)) {
			if (leaf instanceof Number number && ValueText.hasTooManyDigits(number)) {
				return true;
			}
			pauses.letOtherRunsWork();
		}
		return false;
	}

}
