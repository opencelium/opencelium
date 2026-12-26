package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;

import io.opencelium.execution.script.InputName;

/**
 * 1 script of a node, with its place in the workflow: the script of a script node, or a script that gives a value. It does
 * not examine the code or an input.
 */
public final class PlacedScript implements PlacedPart {

	static final String CODE = "code";

	static final String INPUTS = "inputs";

	private final String nodePath;

	private final JsonPlace place;

	private final Map<?, ?> script;

	/**
	 * @param nodePath the JSON Pointer of the node in the workflow
	 * @param place    the place of the script in the node
	 * @param script   the object with the code and the inputs, which a save accepted
	 */
	PlacedScript(String nodePath, JsonPlace place, Map<?, ?> script) {
		this.nodePath = nodePath;
		this.place = place;
		this.script = script;
	}

	/** @return the code as the workflow holds it, because the engine replaces nothing in it */
	public String code() {
		return (String) script.get(CODE);
	}

	/** @return the JSON Pointer of the code in the workflow, for example {@code /draft/nodes/script_1/code} */
	public String codePath() {
		return nodePath + place.inside(CODE).pointer();
	}

	/** @return the name of each input, in the order of the workflow */
	public List<InputName> inputNames() {
		return script.get(INPUTS) instanceof Map<?, ?> inputs
				? inputs.keySet().stream().map(name -> new InputName((String) name)).toList() : List.of();
	}

	/**
	 * @return the parts of the values of all inputs, as {@link PlacedText#allIn} gives the parts of a node. Each
	 *         {@link PlacedNumber} in it is a mistake of the workflow.
	 */
	public List<PlacedPart> inputs() {
		return PlacedText.partsOf(nodePath, place.inside(INPUTS), script.get(INPUTS));
	}

	/** Without the code and the inputs, because they can hold data of an OpenCelium user. */
	@Override
	public String toString() {
		return "PlacedScript[]";
	}

}
