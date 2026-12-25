package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueQuestion;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

/**
 * Gives the value of each {@link OpenValue} of 1 node in 1 execution. It asks for each value 1 time, also when 2
 * examinations need it, so each part of the request has the same value.
 * <p>
 * Before the send, it gives no value of a secret global variable. At the send, it gives only the ones that the headers
 * name, because the URL has an address of each of these.
 */
final class RunFill {

	private final String alias;

	private final RunValues values;

	private final Calculation calculation;

	private final CalculationLimits limits;

	private final Set<String> secretVariables;

	private final Map<OpenValue, Outcome> outcomes = new IdentityHashMap<>();

	/**
	 * @param alias           the alias of the node
	 * @param values          the values that the node reads in this execution
	 * @param calculation     calculates the expressions, and gives the text of a value in a text with other characters
	 * @param limits          the limits of each calculation
	 * @param secretVariables the name of each secret global variable whose value the object can give; empty before the send
	 */
	RunFill(String alias, RunValues values, Calculation calculation, CalculationLimits limits,
			Set<String> secretVariables) {
		this.alias = alias;
		this.values = question -> examined(question, values.answer(question));
		this.calculation = calculation;
		this.limits = limits;
		this.secretVariables = secretVariables;
	}

	/** @return {@code false} when only the send can give the values of all these secret global variables */
	boolean canGive(Set<String> ofTheNode) {
		return secretVariables.containsAll(ofTheNode);
	}

	/**
	 * @param value         a value of the node
	 * @param maxCharacters the most characters of all values of the run in 1 text together
	 * @return the value of the run, or why there is none
	 * @throws IllegalStateException when a reference of the value gives a secret that the object cannot give. The
	 *                               preparation finds each reference to a secret global variable, so this is an error of the
	 *                               engine.
	 */
	Outcome outcomeOf(OpenValue value, long maxCharacters) {
		Outcome known = outcomes.get(value);
		if (known == null) {
			known = switch (value) {
				case OpenValue.OfReference(OpenValue.Reference reference, _, _) -> valueOf(reference);
				case OpenValue.OfExpression expression ->
					outcomeOf(calculation.value(expression.expression(), values, limits));
				case OpenValue.OfText text -> textOf(text, maxCharacters);
			};
			outcomes.put(value, known);
		}
		return known;
	}

	private Outcome valueOf(OpenValue.Reference reference) {
		ValueAnswer answer = values.answer(new ReferenceValue(reference.reference()));
		if (answer instanceof ValueAnswer.Value(Object value, _)) {
			return new Outcome.Given(RunValue.of(value));
		}
		// For another answer, the calculation gives null when the reference permits it, or the error with its message.
		return outcomeOf(calculation.value(reference.expression(), _ -> answer, limits));
	}

	private Outcome outcomeOf(CalculationResult<Object> result) {
		return switch (result) {
			case CalculationResult.Calculated<Object>(Object value, _) -> new Outcome.Given(RunValue.of(value));
			case CalculationResult.Failed<Object> failure -> failed(failure);
		};
	}

	private Outcome textOf(OpenValue.OfText text, long maxCharacters) {
		List<RunText.Part> parts = new ArrayList<>();
		long characters = 0;
		for (OpenValue.Part part : text.parts()) {
			switch (part) {
				case OpenValue.Text(String ofTheNode) -> parts.add(new RunText.Part.OfTheNode(ofTheNode));
				case OpenValue.Reference reference -> {
					switch (calculation.text(reference.expression(), values, limits)) {
						case CalculationResult.Failed<String> failure -> {
							return failed(failure);
						}
						case CalculationResult.Calculated<String>(String value, _) -> {
							if (value == null && !reference.reference().optional()) {
								return new Outcome.NullOfAReference();
							}
							String ofTheRun = value == null ? "" : value;
							characters += ofTheRun.length();
							// Before the next value: many large values in 1 text could fill the memory.
							if (characters > maxCharacters) {
								return new Outcome.TooManyCharacters();
							}
							parts.add(new RunText.Part.OfTheRun(ofTheRun));
						}
					}
				}
			}
		}
		return new Outcome.Given(new RunText(parts));
	}

	private Outcome failed(CalculationResult.Failed<?> failure) {
		NodeErrorCode code = switch (failure.error()) {
			case MISSING_VALUE -> NodeErrorCode.MISSING_VALUE;
			case WRONG_TYPE -> NodeErrorCode.WRONG_TYPE;
			case INCORRECT_VALUE -> NodeErrorCode.INCORRECT_VALUE;
			case SECRET_IN_REQUEST -> NodeErrorCode.SECRET_IN_REQUEST;
			case ABOVE_LIMIT -> NodeErrorCode.ABOVE_LIMIT;
			case SECRET_NOT_PERMITTED -> NodeErrorCode.SECRET_NOT_PERMITTED;
			case WRONG_RESULT -> throw new IllegalStateException(
					"The calculation of a value of the node " + alias + " gave the error of a condition or of a LOOP.");
		};
		return new Outcome.Failed(code, failure.reason().orElse(null), failure.position(), failure.message());
	}

	/** Refuses a secret at its source, so that no calculation and no field gets one without an examined address. */
	private ValueAnswer examined(ValueQuestion question, ValueAnswer answer) {
		boolean isPermitted = question instanceof ReferenceValue(GlobalParam param)
				&& secretVariables.contains(param.name());
		if (answer instanceof ValueAnswer.Value(_, boolean secret) && secret && !isPermitted) {
			throw new IllegalStateException("A value of the node " + alias
					+ " comes from a secret global variable, but the preparation of the node found no such reference.");
		}
		return answer;
	}

	/** What the run gives for 1 value of the node. */
	sealed interface Outcome {

		/**
		 * @param value the value for the field: a {@link RunValue}, a {@link RunText}, a number, a boolean or
		 *              {@code null}
		 */
		record Given(Object value) implements Outcome {

			/** Without the value: it can be a credential, and a log line shows a record. */
			@Override
			public String toString() {
				return "Given[]";
			}

		}

		/** A reference in a text with other characters has the value {@code null} and does not permit it. */
		record NullOfAReference() implements Outcome {

		}

		/** The values of the run in the text have too many characters together. */
		record TooManyCharacters() implements Outcome {

		}

		/**
		 * The run has no value, or the calculation has an error.
		 *
		 * @param code     the kind of the error
		 * @param reason   why the run has no value; {@code null} for each other error
		 * @param position the index of the part with the error in the text of the expression
		 * @param cause    1 full sentence, which shows no value
		 */
		record Failed(NodeErrorCode code, MissingReason reason, int position, String cause) implements Outcome {

		}

	}

}
