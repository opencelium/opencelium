package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;

import io.opencelium.execution.script.InputName;

public final class PlacedScript implements PlacedPart {

	static final String CODE = "code";

	static final String INPUTS = "inputs";

	private final String nodePath;

	private final JsonPlace place;

	private final Map<?, ?> script;

	PlacedScript(String nodePath, JsonPlace place, Map<?, ?> script) {
		this.nodePath = nodePath;
		this.place = place;
		this.script = script;
	}

	public String code() {
		return (String) script.get(CODE);
	}

	public String codePath() {
		return nodePath + place.inside(CODE).pointer();
	}

	public List<InputName> inputNames() {
		return script.get(INPUTS) instanceof Map<?, ?> inputs
				? inputs.keySet().stream().map(name -> new InputName((String) name)).toList() : List.of();
	}

	public List<PlacedPart> inputs() {
		return PlacedText.partsOf(nodePath, place.inside(INPUTS), script.get(INPUTS));
	}

	/** Without the code and the inputs: they can hold data of an OpenCelium user. */
	@Override
	public String toString() {
		return "PlacedScript[]";
	}

}
