package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationError;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.CalculationResult;
import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueQuestion;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.reference.WorkflowReference.GlobalParam;

/**
 * Gives the value of each {@link OpenValue} of 1 node in 1 execution. It asks for each value 1 time and runs each script 1
 * time, also when 2 examinations need the value, so each part of the request has the same value.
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

	private final Optional<FieldScripts> scripts;

	private final Map<OpenValue, Outcome> outcomes = new IdentityHashMap<>();

	/**
	 * For values without a script: the inputs of a script, and the fields of a filled node, which have the results of their
	 * scripts.
	 *
	 * @param alias           as in the constructor with the scripts
	 * @param values          as in the constructor with the scripts
	 * @param calculation     as in the constructor with the scripts
	 * @param limits          as in the constructor with the scripts
	 * @param secretVariables as in the constructor with the scripts
	 */
	RunFill(String alias, RunValues values, Calculation calculation, CalculationLimits limits,
			Set<String> secretVariables) {
		this(alias, values, calculation, limits, secretVariables, Optional.empty());
	}

	/**
	 * @param alias           the alias of the node
	 * @param values          the values that the node reads in this execution
	 * @param calculation     calculates the expressions, and gives the text of a value in a text with other characters
	 * @param limits          the limits of each calculation
	 * @param secretVariables the name of each secret global variable whose value the object can give; empty before the send
	 * @param scripts         runs the scripts of the fields; empty when the fields have none
	 */
	RunFill(String alias, RunValues values, Calculation calculation, CalculationLimits limits,
			Set<String> secretVariables, Optional<FieldScripts> scripts) {
		this.alias = alias;
		this.values = question -> examined(question, values.answer(question));
		this.calculation = calculation;
		this.limits = limits;
		this.secretVariables = secretVariables;
		this.scripts = scripts;
	}

	/** @return the error of each script of the fields that ran and gave no value; empty without such a script */
	List<NodeError> errorsOfTheScripts() {
		return scripts.map(FieldScripts::errors).orElse(List.of());
	}

	/** @return {@code false} when only the send can give the values of all these secret global variables */
	boolean canGive(Set<String> ofTheNode) {
		return secretVariables.containsAll(ofTheNode);
	}

	/**
	 * @param value         a value of the node
	 * @param maxCharacters the most characters of all values of the run in 1 text together
	 * @param errors        the errors of the node until now, which are not complete. The object only reads how many errors of
	 *                      a script still have space.
	 * @return the value of the run, or why there is none
	 * @throws IllegalStateException when a reference of the value gives a secret that the object cannot give. The
	 *                               preparation finds each reference to a secret global variable, so this is an error of the
	 *                               engine. Also for a script when the engine has no script engine, because the examination
	 *                               of the workflow refuses such a run.
	 */
	Outcome outcomeOf(OpenValue value, long maxCharacters, NodeErrors errors) {
		Outcome known = outcomes.get(value);
		if (known == null) {
			known = switch (value) {
				case OpenValue.OfReference(OpenValue.Reference reference, _, _) -> valueOf(reference);
				case OpenValue.OfExpression expression ->
					outcomeOf(calculation.value(expression.expression(), values, limits));
				case OpenValue.OfText text -> textOf(text, maxCharacters);
				case OpenValue.OfScript script ->
					scriptsOfTheFields().outcomeOf(script, ofTheInputs(), errors.ofAScript());
			};
			outcomes.put(value, known);
		}
		return known;
	}

	private FieldScripts scriptsOfTheFields() {
		return scripts.orElseThrow(() -> new IllegalStateException(
				"The node " + alias + " has a script in a field, but the engine has no script engine."));
	}

	/** The inputs of a script get their values from an object of their own, so the values stay only until its end. */
	private RunFill ofTheInputs() {
		return new RunFill(alias, values, calculation, limits, Set.of());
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
		if (failure.error() == CalculationError.WRONG_RESULT) {
			throw new IllegalStateException(
					"The calculation of a value of the node " + alias + " gave the error of a condition or of a LOOP.");
		}
		return Outcome.Failed.of(failure);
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
		 * A script gave no value for the field.
		 *
		 * @param errors the error of each incorrect input, or the one of the script. For a script that did not start after
		 *               another one above a limit, it is the error of the other script.
		 */
		record IncorrectScript(List<NodeError> errors) implements Outcome {

			public IncorrectScript {
				errors = List.copyOf(errors);
			}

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

			static Failed of(CalculationResult.Failed<?> failure) {
				return new Failed(NodeErrorCode.of(failure.error()), failure.reason().orElse(null), failure.position(),
						failure.message());
			}

		}

	}

}
