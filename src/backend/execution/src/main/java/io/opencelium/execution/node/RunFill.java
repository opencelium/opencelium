package io.opencelium.execution.node;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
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

final class RunFill {

	private final String alias;

	private final RunValues values;

	private final Calculation calculation;

	private final CalculationLimits limits;

	private final Set<String> secretVariables;

	private final Optional<FieldScripts> scripts;

	/**
	 * The run gives each value 1 time and each script runs 1 time, also when 2 examinations need the value: each part
	 * of the request must have the same one.
	 */
	private final Map<OpenValue, Outcome> outcomes = new IdentityHashMap<>();

	RunFill(String alias, RunValues values, Calculation calculation, CalculationLimits limits,
			Set<String> secretVariables) {
		this(alias, values, calculation, limits, secretVariables, Optional.empty());
	}

	RunFill(String alias, RunValues values, Calculation calculation, CalculationLimits limits,
			Set<String> secretVariables, Optional<FieldScripts> scripts) {
		this.alias = alias;
		this.values = question -> examined(question, values.answer(question));
		this.calculation = calculation;
		this.limits = limits;
		this.secretVariables = secretVariables;
		this.scripts = scripts;
	}

	/** The scripts of all elements have 1 state, so that no script starts after one above a limit. */
	RunFill ofTheElementForm(RunValues ofAnElement) {
		return new RunFill(alias, ofAnElement, calculation, limits, secretVariables, scripts);
	}

	List<NodeError> errorsOfTheScripts() {
		return scripts.map(FieldScripts::errors).orElse(List.of());
	}

	boolean canGive(Set<String> ofTheNode) {
		return secretVariables.containsAll(ofTheNode);
	}

	/** For a value that an earlier process of the run calculated: no calculation gives it again. */
	void give(OpenValue value, Object given) {
		outcomes.put(value, new Outcome.Given(given));
	}

	/** Each value that it gave for {@code values}, by their number in the list. */
	Map<Integer, Object> givenOf(List<OpenValue> values) {
		Map<Integer, Object> given = new LinkedHashMap<>();
		for (int number = 0; number < values.size(); number++) {
			if (outcomes.get(values.get(number)) instanceof Outcome.Given(Object value)) {
				given.put(number, value);
			}
		}
		return given;
	}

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

	/**
	 * An object of its own, so that the values of the inputs stay in the memory only until the end of the script. It
	 * can give no secret, because no script may get one.
	 */
	RunFill ofTheInputs() {
		return new RunFill(alias, values, calculation, limits, Set.of());
	}

	private Outcome valueOf(OpenValue.Reference reference) {
		ValueAnswer answer = values.answer(new ReferenceValue(reference.reference()));
		if (answer instanceof ValueAnswer.Value(Object value, _)) {
			return new Outcome.Given(RunValue.of(value));
		}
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

	sealed interface Outcome {

		record Given(Object value) implements Outcome {

			/** Without the value, which can be a credential: a log line can show the text of a record. */
			@Override
			public String toString() {
				return "Given[]";
			}

		}

		record NullOfAReference() implements Outcome {

		}

		record TooManyCharacters() implements Outcome {

		}

		record IncorrectScript(List<NodeError> errors) implements Outcome {

			public IncorrectScript {
				errors = List.copyOf(errors);
			}

		}

		record Failed(NodeErrorCode code, MissingReason reason, int position, String cause) implements Outcome {

			static Failed of(CalculationResult.Failed<?> failure) {
				return new Failed(NodeErrorCode.of(failure.error()), failure.reason().orElse(null), failure.position(),
						failure.message());
			}

		}

	}

}
