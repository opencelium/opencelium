package io.opencelium.core.testsupport.fixture;

import java.util.List;
import java.util.Map;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.assertj.core.api.Assertions.assertThat;

/// The stop scripts of a converted old template file, and the fixed texts that a warning has for each cause. The texts
/// are typed here and not read from core, so that a test finds a changed one.
public final class StopScripts {

	/// In the order that decides when a place has more than 1 cause.
	public static final List<Cause> CAUSES = List.of(
			new Cause("credential", "The old file has a typed credential, and a workflow does not accept it.",
					"Enter the missing header with a placeholder of the connector, for example {token}. In a request node,"
							+ " use a secret global variable with the address of the node. Then remove this script node."),
			new Cause("refused", "The converted part breaks a rule of a workflow.",
					"Enter this part again. A save names each error. Then remove the script node, if there is one."),
			new Cause("xml-response", "The value comes from an XML response, and a path reads only JSON.",
					"Read the full response as a text in an input of a script, for example {#getUser_1.rs.body.$}. Find the"
							+ " value in this text, and return it."),
			new Cause("xml-request", "OpenCelium cannot make an XML body from fields.",
					"Enter the XML as 1 text in the body. Set contentType to text/plain, and the header Content-Type to"
							+ " application/xml. Ignore the warning about the 2 formats."),
			new Cause("global-variable-write", "Core has no rule for a change of a global variable.",
					"Remove this change, and keep the other code. An OpenCelium user can change the value in the global"
							+ " variable."),
			new Cause("other-language", "The old code is not JavaScript.",
					"Write the code again in JavaScript, and return the value."),
			new Cause("unknown-source", "The old file does not tell correctly which step or field gives the value.",
					"Enter the reference to the node and its field."),
			new Cause("unknown-round",
					"The reference reads a LOOP that is not around this node, or that goes through other data.",
					"Enter a reference to the correct LOOP, or move this node into that LOOP."),
			new Cause("two-lists", "The condition compares 2 lists.",
					"Select 1 element of 1 list, for example with [0], or examine each element in a LOOP."),
			new Cause("dates", "The condition compares dates, and an expression has no dates.",
					"Compare the dates in a script that returns true or false."),
			new Cause("condition", "Core has no rule for this condition.",
					"Enter an expression, or a script that returns true or false."),
			new Cause("list", "Core has no rule for the list of this LOOP.",
					"Enter a reference to a list, or a script that returns a list."),
			new Cause("code", "Core cannot convert this code.",
					"Correct the code in the comment, give each variable as an input, and return the value."),
			new Cause("jump", "A workflow has no jump.",
					"Build the same order with an IF or a LOOP. Then remove this script node."),
			new Cause("webhook-step", "A webhook is not a node of a workflow.",
					"Make a webhook for this workflow, and read its data with a reference, for example"
							+ " {#webhook.body.$.id}. Then remove this script node."),
			new Cause("unknown-step", "Core does not know this type of step.",
					"Add the correct node. Then remove this script node."),
			new Cause("other", "Core has no rule for this part.", "Enter this part again."));

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private StopScripts() {
	}

	/// Each text as the cause, also one that is no cause of the list.
	public static String lastLine(String cause) {
		return "throw new Error('Not converted: " + cause + ". Replace this script.');";
	}

	public static String lastLineOf(String code) {
		return code.substring(code.lastIndexOf('\n') + 1);
	}

	public static List<String> commentOf(String code) {
		List<String> lines = code.lines().toList();
		return lines.subList(0, lines.size() - 1);
	}

	public static String inAField(String code) {
		ObjectNode value = JSON.createObjectNode();
		value.putObject("$oc_script").put("code", code);
		return value.toString();
	}

	public static String asANode(String code) {
		return JSON.createObjectNode().put("type", "script").put("code", code).toString();
	}

	public static Map<String, Object> warning(String alias, String path, String cause) {
		Cause texts = causeWith(cause);
		return Map.of("alias", alias, "path", path, "code", "stop-script", "cause", texts.name(), "message",
				texts.message(), "repair", texts.repair());
	}

	private static Cause causeWith(String name) {
		List<Cause> found = CAUSES.stream().filter(cause -> cause.name().equals(name)).toList();
		assertThat(found).as("the causes with the name %s", name).hasSize(1);
		return found.getFirst();
	}

	public record Cause(String name, String message, String repair) {

		/// Short, because it is a part of the name of a test.
		@Override
		public String toString() {
			return name;
		}

	}

}
