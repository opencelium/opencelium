package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.List;

import io.opencelium.execution.authentication.Refusal;
import io.opencelium.execution.authentication.RequestMessages;
import io.opencelium.execution.authentication.RunOutcome;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.request.ItemLimitException;
import io.opencelium.execution.request.ItemValues;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.script.ScriptOutcome;

/**
 * Collects the errors of 1 node, in the order in which the caller finds them, and writes their messages. A message names
 * the field and the alias, and it tells the cause and the repair. No operation takes a value of the node or of the run,
 * because a value can be a credential.
 * <p>
 * A field that has the cursor of a page is an exception: its value is not in the workflow, so its message names the list
 * and the pagination.
 */
final class NodeErrors {

	private static final int MAX_ERRORS = 100;

	private static final String ANOTHER_VALUE = "Set another value in the workflow.";

	private final String alias;

	private final String path;

	private final List<Integer> round;

	/** {@code null} when no field has the cursor of a page. */
	private final NodeField cursor;

	/** {@value #MAX_ERRORS} for a node, and only the rest of them for 1 script of it. */
	private final int maxErrors;

	private final List<NodeError> errors = new ArrayList<>();

	private boolean endedByTheSize;

	/**
	 * @param alias the alias of the node
	 * @param path  the JSON Pointer of the node in the workflow
	 * @param round the current rounds of the LOOPs around the node; empty for a node outside a LOOP, and in the preparation
	 */
	NodeErrors(String alias, String path, List<Integer> round) {
		this(alias, path, round, null);
	}

	/**
	 * @param alias  the alias of the node
	 * @param path   the JSON Pointer of the node in the workflow
	 * @param round  the current rounds of the LOOPs around the node; empty for a node outside a LOOP, and in the
	 *               preparation
	 * @param cursor the field that has the cursor of a page in this request; {@code null} for none
	 */
	NodeErrors(String alias, String path, List<Integer> round, NodeField cursor) {
		this(alias, path, round, cursor, MAX_ERRORS);
	}

	private NodeErrors(String alias, String path, List<Integer> round, NodeField cursor, int maxErrors) {
		this.alias = alias;
		this.path = path;
		this.round = round;
		this.cursor = cursor;
		this.maxErrors = maxErrors;
	}

	/** @return no error yet, for another examination of the same node in the same round */
	NodeErrors ofAnotherExamination() {
		return new NodeErrors(alias, path, round, cursor);
	}

	/**
	 * The path of an error can be long, and a node can have many scripts with many inputs. So a script collects only the
	 * errors for which the node still has space.
	 *
	 * @return no error yet, for 1 script of the same node. {@link #addAll} then gives the node its errors.
	 */
	NodeErrors ofAScript() {
		return new NodeErrors(alias, path, round, cursor, maxErrors - errors.size());
	}

	/** @param ofAScript the errors of 1 script of the node. The node possibly has them already, from another field. */
	void addAll(List<NodeError> ofAScript) {
		ofAScript.forEach(this::add);
	}

	boolean isEmpty() {
		return errors.isEmpty();
	}

	/**
	 * @return {@code true} after {@value #MAX_ERRORS} errors, and after the error for a request that is too large. The node
	 *         gets no other error then, so the caller can stop.
	 */
	boolean areComplete() {
		return endedByTheSize || errors.size() == maxErrors;
	}

	List<NodeError> list() {
		return errors;
	}

	/**
	 * The run has no value for a reference of the field.
	 *
	 * @param failure       why the run has no value
	 * @param canPermitNull {@code true} when the field also accepts a reference that permits a missing value
	 */
	void noValueOfTheRun(NodeField field, RunFill.Outcome.Failed failure, boolean canPermitNull) {
		String repair = "Correct the reference in the workflow.";
		addOfTheRun(field, failure, null, "has no value of the run.",
				canPermitNull && failure.code() == NodeErrorCode.MISSING_VALUE
						? repair + " A question mark at its end permits a missing value." : repair);
	}

	/**
	 * An expression has no result.
	 *
	 * @param expression the text of the expression
	 * @param failure    the error of its calculation
	 */
	void incorrectExpression(NodeField expression, RunFill.Outcome.Failed failure) {
		addOfTheRun(expression, failure, failure.position(), "has no result.", "Correct the expression in the workflow.");
	}

	private void addOfTheRun(NodeField field, RunFill.Outcome.Failed failure, Integer position, String effect,
			String repair) {
		String ofTheCode = failure.code() == NodeErrorCode.ABOVE_LIMIT ? "Use smaller values in the workflow." : repair;
		add(field, failure.code(), failure.reason(), position,
				message(field, effect, failure.cause() + " " + ofTheCode));
	}

	/**
	 * A value names a secret global variable, and it is not in a header of a {@code request} node.
	 *
	 * @param field    the field of the value, or the text of its expression
	 * @param position the index of the reference in the text of the expression; {@code null} outside an expression
	 */
	void secretAtAnotherPlace(NodeField field, Integer position) {
		add(field, NodeErrorCode.SECRET_PLACE, null, position,
				message(field,
						"has a reference to a secret global variable. Only a header of a request node can have one.",
						"Use another reference in the workflow, or move this one to such a header."));
	}

	/**
	 * The field does not accept {@code null} from a reference without a question mark.
	 *
	 * @param canPermitNull {@code true} when the field also accepts a reference that permits a missing value
	 */
	void nullOfAReference(NodeField field, boolean canPermitNull) {
		add(field, NodeErrorCode.WRONG_TYPE, "gets null from its reference.", canPermitNull
				? "Add a question mark at the end of the reference in the workflow, or use another reference."
				: "Use another reference in the workflow.");
	}

	/** The values of the run alone are above the limit of the field, before a writer has the text of the field. */
	void tooManyCharactersOfTheRun(NodeField field) {
		if (field.equals(NodeField.URL)) {
			tooLongUrl();
		}
		else {
			tooManyCharacters(field);
		}
	}

	/** An authentication step that the node needs cannot go out. */
	void stepThatCannotGoOut(String stepId, Refusal reason) {
		String step = "The authentication step " + stepId + " of the connector of the node " + alias + " ";
		switch (reason) {
			case RunOutcome.NoAddress _ -> add(NodeField.CONNECTOR, NodeErrorCode.NO_ADDRESS,
					step + "has no address. Examine its URL in the invoker and the values of the connector.");
			case RunOutcome.NewAddress _ -> add(NodeField.CONNECTOR, NodeErrorCode.NEW_ADDRESS, step
					+ "has an address that the connector does not accept. Accept the address in the connector.");
			case Refusal.IncorrectValue _ -> add(NodeField.CONNECTOR, NodeErrorCode.INCORRECT_VALUE, step
					+ "has an incorrect value. Examine its request in the invoker and the values of the connector.");
		}
	}

	void methodWithoutText() {
		add(NodeField.METHOD, NodeErrorCode.WRONG_TYPE, "must be a text.",
				"Set a method in the workflow, for example GET.");
	}

	void incorrectMethod() {
		add(NodeField.METHOD, NodeErrorCode.INCORRECT_VALUE, "is CONNECT, TRACE or no method of HTTP.",
				"Set another method in the workflow, for example GET.");
	}

	void urlWithoutAddress() {
		add(NodeField.URL, NodeErrorCode.NO_ADDRESS, "has no address.",
				"Set a URL with http or https, a host and a correct port in the workflow.");
	}

	void urlWithANewAddress() {
		add(NodeField.URL, NodeErrorCode.NEW_ADDRESS, "has an address that its connector does not accept.",
				"Use an address of the connector in the workflow.");
	}

	/** The URL of a {@code request} node, which has no connector. Its headers name 1 or more secret global variables. */
	void urlWithANewAddressForASecret() {
		add(NodeField.URL, NodeErrorCode.NEW_ADDRESS,
				"has an address that a secret global variable in a header does not accept.",
				"Use an address of this global variable in the workflow, or add the address to the global variable.");
	}

	void urlWithACredential() {
		add(NodeField.URL, NodeErrorCode.INCORRECT_VALUE, "has a username or a password.",
				"Remove it from the URL in the workflow, and use a header for the credential.");
	}

	/** The query of the URL has a parameter that the pagination sets for each page. */
	void urlWithThePageParameter() {
		add(NodeField.URL, NodeErrorCode.INCORRECT_VALUE, "has the query parameter that the pagination sets.",
				"Remove it from the URL in the workflow, and set it as a query parameter of the request.");
	}

	/** The JSON type of a start value of the pagination is no number and no text. */
	void startValueOfAnotherType(NodeField field) {
		add(field, NodeErrorCode.WRONG_TYPE, "must be a whole number, because the pagination starts at it.",
				"Set the start value of the list in the workflow, for example 0 for an offset.");
	}

	void incorrectStartValue(NodeField field) {
		add(field, NodeErrorCode.INCORRECT_VALUE, "must be a whole number of 0 or more with " + PageNumber.MAX_DIGITS
				+ " digits or less, because the pagination starts at it.",
				"Set another number in the workflow, or in the invoker when the workflow has none.");
	}

	/** The target of the pagination is a field in this value. */
	void noObjectForThePagination(NodeField field) {
		add(field, NodeErrorCode.WRONG_TYPE, "must be an object, because the pagination sets a field in it.",
				"Set an object in the workflow.");
	}

	/** A field that accepts only 1 value has another value. */
	void noSingleValue(NodeField field) {
		add(field, NodeErrorCode.WRONG_TYPE, "must be a text, a number, true or false.", ANOTHER_VALUE);
	}

	/** A field that accepts 1 or more values has another value. */
	void noValues(NodeField field) {
		add(field, NodeErrorCode.WRONG_TYPE, "must be a text, a number, true, false, null or a list of these values.",
				ANOTHER_VALUE);
	}

	void tooManyDigits(NodeField field) {
		add(field, NodeErrorCode.INCORRECT_VALUE,
				"has a number with more than " + ValueText.MAX_DIGITS + " digits.", "Set another number in the workflow.");
	}

	/** The text of a path parameter would change the path of the URL. */
	void noPartOfAPath(NodeField field) {
		add(field, NodeErrorCode.INCORRECT_VALUE, "cannot be empty, \".\" or \"..\".", ANOTHER_VALUE);
	}

	/**
	 * This error is the last one of the node.
	 *
	 * @param field the field with which the request is too large
	 */
	void tooManyCharacters(NodeField field) {
		add(field, NodeErrorCode.INCORRECT_VALUE,
				"makes the request too large. The parameters, the headers and the fields of a form can have "
						+ RequestLimits.MAX_CHARACTERS + " characters together.",
				"Use shorter values or fewer values in the workflow.");
		endedByTheSize = true;
	}

	/**
	 * A field names an item that is above a limit.
	 *
	 * @param limit the limit; the error for {@code CHARACTERS} is the last one of the node, because each later item is
	 *              above this limit too
	 */
	void aboveAnItemLimit(NodeField field, ItemLimitException.Limit limit) {
		// A cursor names no item, so the cause is always another part of the field.
		switch (limit) {
			case CHARACTERS -> {
				add(field, NodeErrorCode.INCORRECT_VALUE,
						message(field,
								"makes the request too large. The values of all placeholders can have "
										+ RequestLimits.MAX_CHARACTERS + " characters together.",
								"Use fewer placeholders in the workflow or shorter values in the connector."));
				endedByTheSize = true;
			}
			case SEQUENCE -> add(field, NodeErrorCode.INCORRECT_VALUE,
					message(field,
							"has a placeholder of an item that needs more than " + ItemValues.MAX_SEQUENCE_LENGTH
									+ " computed items in a sequence.",
							"Use fewer computed items in the invoker."));
		}
	}

	/** The URL of any node, with the values of its placeholders. This error is the last one of the node. */
	void tooLongUrl() {
		add(NodeField.URL, NodeErrorCode.INCORRECT_VALUE,
				"is too long. The encoded URL with the values of its placeholders can have "
						+ RequestLimits.MAX_CHARACTERS + " characters.",
				"Use a shorter URL or shorter values.");
		endedByTheSize = true;
	}

	void incorrectHeaderName(NodeField field) {
		add(field, NodeErrorCode.INCORRECT_VALUE, "has an empty name or a name with a character that is not permitted.",
				"Use only letters, digits and hyphens for the name in the workflow.");
	}

	void repeatedHeader(NodeField field) {
		add(field, NodeErrorCode.INCORRECT_VALUE,
				"has the name of another header, because upper case and lower case are the same.",
				"Remove 1 of the 2 headers in the workflow.");
	}

	/** A header, or a media type that goes out as a header, has a character that would break the request. */
	void incorrectCharacter(NodeField field) {
		add(field, NodeErrorCode.INCORRECT_VALUE,
				"has a character that a header cannot have, for example a line break.",
				"Remove the character in the workflow.");
	}

	/** @param field the field whose media type gives the format */
	void unknownFormat(NodeField field) {
		add(field, NodeErrorCode.UNKNOWN_FORMAT, "The engine cannot write the format of the body of the node " + alias
				+ ". Set a media type of JSON, of a form or of a text in the workflow.");
	}

	void formWithoutObject() {
		add(NodeField.BODY, NodeErrorCode.WRONG_TYPE, "must be an object, because its format is a form.",
				"Set an object or another media type in the workflow.");
	}

	void textWithoutSingleValue() {
		add(NodeField.BODY, NodeErrorCode.WRONG_TYPE,
				"must be a text, a number, true or false, because its format is a text.",
				"Set another value or another media type in the workflow.");
	}

	void tooManyLevels() {
		add(NodeField.BODY, NodeErrorCode.INCORRECT_VALUE, "has too many levels of objects and lists.",
				"Remove levels in the workflow.");
	}

	/**
	 * A script gave no value.
	 *
	 * @param script the field with the script
	 * @param reason why it gave none, as the script runner gives it. So an error name is a standard name of JavaScript and
	 *               no text of the code.
	 */
	void scriptWithoutAValue(NodeField script, ScriptOutcome.NoValue reason) {
		switch (reason) {
			case ScriptOutcome.Failed(String error, Integer line) -> add(script, NodeErrorCode.SCRIPT_FAILED, null, null,
					line, error,
					message(script, "stopped with the error " + error + (line == null ? "." : " in line " + line + "."),
							"Correct the code in the workflow, or the values of its inputs."));
			case ScriptOutcome.WrongResult _ -> add(script, NodeErrorCode.WRONG_RESULT,
					"gave no value that JSON can have.",
					"Return such a value in the code in the workflow, for example null when the script has no result.");
			case ScriptOutcome.AboveLimit(ScriptOutcome.Limit limit, int value) -> scriptAboveALimit(script, limit, value);
		}
	}

	/**
	 * The script of a condition returned another value than {@code true} or {@code false}, or it gave no value that JSON
	 * can have.
	 */
	void scriptWithoutATruthValue(NodeField script) {
		add(script, NodeErrorCode.WRONG_RESULT, "did not return true or false.",
				"Return true or false in the code in the workflow. A text, a number or null is no such value.");
	}

	/** The script gave a value, but the value is above a limit of the run for each value that a node calculates. */
	void scriptWithATooLargeValue(NodeField script) {
		add(script, NodeErrorCode.ABOVE_LIMIT,
				"gave a value with too many levels of objects and lists or with a number of too many digits, or a value that"
						+ " needs more memory or more time than a calculation of the run can have.",
				"Return a smaller value in the code in the workflow.");
	}

	private void scriptAboveALimit(NodeField script, ScriptOutcome.Limit limit, int value) {
		switch (limit) {
			case TIME -> add(script, NodeErrorCode.ABOVE_LIMIT,
					"needs more time than the setting runs.max-script-seconds permits. Its value is " + value + ".",
					"Correct a loop without an end in the code in the workflow, use smaller inputs, or set a higher value"
							+ " for the setting.");
			case MEMORY -> add(script, NodeErrorCode.ABOVE_LIMIT,
					"needs more memory than the setting runs.max-script-memory-mb permits. Its value is " + value + ".",
					"Use smaller inputs or less data in the code in the workflow, or set a higher value for the setting.");
			case PROCESS_MEMORY -> add(script, NodeErrorCode.ABOVE_LIMIT,
					"needs more memory than the process of the engine has for its scripts, which is " + value + " MB.",
					"Use smaller inputs or less data in the code in the workflow, or give the process more memory. A higher"
							+ " setting does not help.");
		}
	}

	/** @param cause the end of the sentence that starts with the field and the node */
	private void add(NodeField field, NodeErrorCode code, String cause, String repair) {
		add(field, code, hasTheCursor(field) ? RequestMessages.ofAnIncorrectNextValue(alias)
				: message(field, cause, repair));
	}

	private String message(NodeField field, String cause, String repair) {
		return "The " + field.name() + " of the node " + alias + " " + cause + " " + repair;
	}

	/**
	 * @return {@code true} for the field of the cursor and for each field around it. These fields were correct in the
	 *         request of the page before, so only the cursor can make them incorrect.
	 */
	private boolean hasTheCursor(NodeField field) {
		return cursor != null && (cursor.pointer() + "/").startsWith(field.pointer() + "/");
	}

	private void add(NodeField field, NodeErrorCode code, String message) {
		add(field, code, null, null, message);
	}

	private void add(NodeField field, NodeErrorCode code, MissingReason reason, Integer position, String message) {
		add(field, code, reason, position, null, null, message);
	}

	/** A field gets only its first error, because 2 examinations can find the same cause in it. */
	private void add(NodeField field, NodeErrorCode code, MissingReason reason, Integer position, Integer line,
			String error, String message) {
		add(new NodeError(alias, round, path + field.pointer(), code, reason, position, line, error, message));
	}

	private void add(NodeError error) {
		if (!areComplete() && errors.stream().noneMatch(earlier -> earlier.path().equals(error.path()))) {
			errors.add(error);
		}
	}

}
