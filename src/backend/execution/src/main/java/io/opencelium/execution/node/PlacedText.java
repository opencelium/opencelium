package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.script.ScriptForm;

/**
 * 1 text of a node in which the engine reads references, with its place in the workflow: an expression, or another text
 * that has the start of a reference. The class knows these places for each node type. It does not examine a text.
 * <p>
 * An object writes its JSON Pointer only for a caller that asks for it. A few long names can be around very many texts, so
 * the pointers of all texts of a workflow can need gigabytes.
 */
public final class PlacedText {

	private static final String CONDITION = "condition";

	private static final String ITEMS = "items";

	private static final String INPUTS = "inputs";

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

	/**
	 * Finds the texts at the places that can have a reference: the URL, the media type and each value of a request, each
	 * input of a script, the condition of an IF, and the items of a LOOP. A script can also be in place of one of the other
	 * values, and it then has the texts of its inputs there. A name in an object is no value, so its characters are no
	 * reference. The method of a request and the code of a script have none either.
	 *
	 * @param type the type of the node
	 * @param path the JSON Pointer of the node in the workflow, for example {@code /draft/nodes/createCI_1}
	 * @param node the JSON object of the node as the workflow holds it, which a save accepted
	 * @return each expression, and each other text with the start of a reference, in the order of these places
	 */
	public static List<PlacedText> allIn(NodeType type, String path, Map<String, ?> node) {
		List<PlacedText> texts = new ArrayList<>();
		switch (type) {
			case OPERATION, REQUEST -> List.of(NodeFields.URL, NodeFields.CONTENT_TYPE, NodeFields.REQUEST)
				.forEach(field -> addValues(path, FULL_NODE.inside(field), node.get(field), texts));
			case SCRIPT -> addInputs(path, FULL_NODE, node, texts);
			case IF -> addExpressionOrScript(path, FULL_NODE.inside(CONDITION), node.get(CONDITION), texts);
			case LOOP -> addExpressionOrScript(path, FULL_NODE.inside(ITEMS), node.get(ITEMS), texts);
			case PARALLEL -> {
			}
		}
		return texts;
	}

	private static void addExpressionOrScript(String nodePath, JsonPlace place, Object value, List<PlacedText> texts) {
		if (ScriptForm.isScript(value)) {
			addValues(nodePath, place, value, texts);
		}
		else {
			texts.add(new PlacedText(nodePath, place, (String) value, true));
		}
	}

	/** @param script the object with the code and the inputs. The engine replaces nothing in the code. */
	private static void addInputs(String nodePath, JsonPlace place, Map<?, ?> script, List<PlacedText> texts) {
		addValues(nodePath, place.inside(INPUTS), script.get(INPUTS), texts);
	}

	/** A save limits the levels of a workflow, so the recursion has a limit too. */
	private static void addValues(String nodePath, JsonPlace place, Object value, List<PlacedText> texts) {
		switch (value) {
			case String text when text.contains(OpenValueReader.REFERENCE_START) ->
				texts.add(new PlacedText(nodePath, place, text, false));
			case Map<?, ?> object when ScriptForm.isScript(object) ->
				addInputs(nodePath, place.inside(ScriptForm.KEY), (Map<?, ?>) object.get(ScriptForm.KEY), texts);
			case Map<?, ?> object -> object.forEach((name, member) -> {
				JsonPlace inside = place.inside((String) name);
				if (OpenValueReader.EXPRESSION.equals(name) && member instanceof String expression) {
					texts.add(new PlacedText(nodePath, inside, expression, true));
				}
				else {
					addValues(nodePath, inside, member, texts);
				}
			});
			case List<?> list -> {
				for (int i = 0; i < list.size(); i++) {
					addValues(nodePath, place.inside(Integer.toString(i)), list.get(i), texts);
				}
			}
			case null, default -> {
			}
		}
	}

	/** @return the JSON Pointer of the text in the workflow, for example {@code /draft/nodes/if_1/condition} */
	public String path() {
		return nodePath + place.pointer();
	}

	/** @return the full text; for an expression, without the object around it */
	public String text() {
		return text;
	}

	/** @return {@code true} for an expression, in which a quoted text has no reference */
	public boolean isExpression() {
		return expression;
	}

	/** Without the text and its place: the text can be a credential, and a log line can show an object. */
	@Override
	public String toString() {
		return "PlacedText[expression=" + expression + "]";
	}

}
