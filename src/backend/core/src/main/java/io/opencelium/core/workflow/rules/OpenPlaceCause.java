package io.opencelium.core.workflow.rules;

import java.util.Arrays;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

/// Why a part of an old template file got a stop script. Core stores no cause: only the last line of the code of the
/// stop script has it.
public enum OpenPlaceCause {

	CREDENTIAL("credential", "The old file has a typed credential, and a workflow does not accept it.",
			"Enter the missing header with a placeholder of the connector, for example {token}. In a request node, use a"
					+ " secret global variable with the address of the node. Then remove this script node."),

	REFUSED("refused", "The converted part breaks a rule of a workflow.",
			"Enter this part again. A save names each error. Then remove the script node, if there is one."),

	XML_RESPONSE("xml-response", "The value comes from an XML response, and a path reads only JSON.",
			"Read the full response as a text in an input of a script, for example {#getUser_1.rs.body.$}. Find the"
					+ " value in this text, and return it."),

	XML_REQUEST("xml-request", "OpenCelium cannot make an XML body from fields.",
			"Enter the XML as 1 text in the body. Set contentType to text/plain, and the header Content-Type to"
					+ " application/xml. Ignore the warning about the 2 formats."),

	GLOBAL_VARIABLE_WRITE("global-variable-write", "Core has no rule for a change of a global variable.",
			"Remove this change, and keep the other code. An OpenCelium user can change the value in the global"
					+ " variable."),

	OTHER_LANGUAGE("other-language", "The old code is not JavaScript.",
			"Write the code again in JavaScript, and return the value."),

	UNKNOWN_SOURCE("unknown-source", "The old file does not tell correctly which step or field gives the value.",
			"Enter the reference to the node and its field."),

	UNKNOWN_ROUND("unknown-round",
			"The reference reads a LOOP that is not around this node, or that goes through other data.",
			"Enter a reference to the correct LOOP, or move this node into that LOOP."),

	TWO_LISTS("two-lists", "The condition compares 2 lists.",
			"Select 1 element of 1 list, for example with [0], or examine each element in a LOOP."),

	DATES("dates", "The condition compares dates, and an expression has no dates.",
			"Compare the dates in a script that returns true or false."),

	CONDITION("condition", "Core has no rule for this condition.",
			"Enter an expression, or a script that returns true or false."),

	LIST("list", "Core has no rule for the list of this LOOP.",
			"Enter a reference to a list, or a script that returns a list."),

	CODE("code", "Core cannot convert this code.",
			"Correct the code in the comment, give each variable as an input, and return the value."),

	JUMP("jump", "A workflow has no jump.",
			"Build the same order with an IF or a LOOP. Then remove this script node."),

	WEBHOOK_STEP("webhook-step", "A webhook is not a node of a workflow.",
			"Make a webhook for this workflow, and read its data with a reference, for example {#webhook.body.$.id}."
					+ " Then remove this script node."),

	UNKNOWN_STEP("unknown-step", "Core does not know this type of step.",
			"Add the correct node. Then remove this script node."),

	OTHER("other", "Core has no rule for this part.", "Enter this part again.");

	private static final String LINE_START = "throw new Error('Not converted: ";

	/// A converted script ends with its `return` line, so only a stop script ends with this text.
	private static final String LINE_END = ". Replace this script.');";

	private final String code;

	private final String message;

	private final String repair;

	OpenPlaceCause(String code, String message, String repair) {
		this.code = code;
		this.message = message;
		this.repair = repair;
	}

	public String lastLine() {
		return LINE_START + code + LINE_END;
	}

	/// The order of the constants decides which cause counts when a place has more than 1.
	public static OpenPlaceCause first(OpenPlaceCause one, OpenPlaceCause other) {
		return one.compareTo(other) <= 0 ? one : other;
	}

	/// Empty for a code that is no stop script. A text that is no cause of this list gives `OTHER`, whose texts are
	/// correct for each part.
	public static Optional<OpenPlaceCause> ofStopScript(@Nullable Object code) {
		if (!(code instanceof String text && text.endsWith(LINE_END))) {
			return Optional.empty();
		}
		int start = text.lastIndexOf('\n') + 1;
		if (!text.startsWith(LINE_START, start)) {
			return Optional.empty();
		}
		String named = text.substring(start + LINE_START.length(), text.length() - LINE_END.length());
		return Optional.of(Arrays.stream(values()).filter(cause -> cause.code.equals(named)).findFirst().orElse(OTHER));
	}

	String code() {
		return code;
	}

	String message() {
		return message;
	}

	String repair() {
		return repair;
	}

}
