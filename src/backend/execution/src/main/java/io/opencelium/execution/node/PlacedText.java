package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.script.ScriptForm;

public final class PlacedText implements PlacedPart {

	static final String CONDITION = "condition";

	private static final String ITEMS = "items";

	private static final JsonPlace FULL_NODE = JsonPlace.ofFull(new NodeField("", "node"));

	private final String nodePath;

	private final JsonPlace place;

	private final String text;

	private final boolean expression;

	private PlacedText(String nodePath, JsonPlace place, String text, boolean expression) {
		this.nodePath = nodePath;
		this.place = place;
		this.text = text;
		this.expression = expression;
	}

	public static List<PlacedPart> allIn(NodeType type, String path, Map<String, ?> node) {
		List<PlacedPart> parts = new ArrayList<>();
		switch (type) {
			case OPERATION, REQUEST -> List.of(NodeFields.URL, NodeFields.CONTENT_TYPE, NodeFields.REQUEST)
				.forEach(field -> addValues(path, FULL_NODE.inside(field), node.get(field), parts));
			case SCRIPT -> parts.add(new PlacedScript(path, FULL_NODE, node));
			case IF -> addExpressionOrScript(path, FULL_NODE.inside(CONDITION), node.get(CONDITION), parts);
			case LOOP -> addExpressionOrScript(path, FULL_NODE.inside(ITEMS), node.get(ITEMS), parts);
			case PARALLEL -> {
			}
		}
		return parts;
	}

	static List<PlacedPart> partsOf(String nodePath, JsonPlace place, Object value) {
		List<PlacedPart> parts = new ArrayList<>();
		addValues(nodePath, place, value, parts);
		return parts;
	}

	private static void addExpressionOrScript(String nodePath, JsonPlace place, Object value, List<PlacedPart> parts) {
		if (ScriptForm.isScript(value)) {
			addValues(nodePath, place, value, parts);
		}
		else {
			parts.add(new PlacedText(nodePath, place, (String) value, true));
		}
	}

	/** A save limits the levels of a workflow, so the recursion cannot fill the stack. */
	private static void addValues(String nodePath, JsonPlace place, Object value, List<PlacedPart> parts) {
		switch (value) {
			case String text when text.contains(OpenValueReader.REFERENCE_START) ->
				parts.add(new PlacedText(nodePath, place, text, false));
			case Number number when ValueText.hasTooManyDigits(number) -> parts.add(new PlacedNumber(nodePath, place));
			case Map<?, ?> object when ScriptForm.isScript(object) -> parts
				.add(new PlacedScript(nodePath, place.inside(ScriptForm.KEY), (Map<?, ?>) object.get(ScriptForm.KEY)));
			case Map<?, ?> object -> object.forEach((name, member) -> {
				JsonPlace inside = place.inside((String) name);
				if (OpenValueReader.EXPRESSION.equals(name) && member instanceof String expression) {
					parts.add(new PlacedText(nodePath, inside, expression, true));
				}
				else {
					addValues(nodePath, inside, member, parts);
				}
			});
			case List<?> list -> {
				for (int i = 0; i < list.size(); i++) {
					addValues(nodePath, place.inside(Integer.toString(i)), list.get(i), parts);
				}
			}
			case null, default -> {
			}
		}
	}

	public String path() {
		return nodePath + place.pointer();
	}

	public String text() {
		return text;
	}

	public boolean isExpression() {
		return expression;
	}

	/** Without the text and its place: the text can be a credential, and a log line can show an object. */
	@Override
	public String toString() {
		return "PlacedText[expression=" + expression + "]";
	}

}
