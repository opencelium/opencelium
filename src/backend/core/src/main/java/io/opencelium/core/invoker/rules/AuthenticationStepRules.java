package io.opencelium.core.invoker.rules;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.StepReference;

/**
 * The rules of the authentication steps that compare a step with the other parts of the file:
 * <ul>
 * <li>An authentication step runs only when an operation uses 1 of its step items, so a step that the text of no step
 * item names has the error {@link CheckErrorCode#UNUSED_STEP}, at the step. Only the step reference in the text of a
 * step item names a step: a {@code lifetime} and a step reference in a request text do not. The step ID of the
 * reference and the ID of the step are compared in the same case.</li>
 * <li>When the text of a step item is not 1 correct step reference, the check cannot find the step of the item, so
 * the rule gives no error {@code unused-step} at all, for each step, until the user repairs the text. The error of
 * that text, which {@link StepReferenceRules} gives, tells the user to do it. An item with an incorrect placeholder
 * before a step reference is a computed item, as {@link ItemKind} defines it, so it does not hide the unused steps.
 * Each other error stays.</li>
 * <li>The ID of an authentication step is not the ID of an operation in {@code operations}, in the same case. The
 * error {@link CheckErrorCode#STEP_ID_IN_USE} is at the attribute {@code id} of the step, and the operation has no
 * error.</li>
 * </ul>
 * A file without the element {@code authentication} has no step and no error of this rule set. The rule set keeps
 * only the IDs, which are parts of the model and not copies, and it reads the text of a step item a constant number of
 * times.
 */
final class AuthenticationStepRules implements RuleSet {

	private static final String ID = "id";

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		List<Operation> steps = invoker.authentication();
		if (steps == null) {
			return;
		}
		Set<String> operationIds = new HashSet<>();
		for (Operation operation : invoker.operations()) {
			operationIds.add(operation.id());
		}
		for (Operation step : steps) {
			if (operationIds.contains(step.id())) {
				errors.add(step, ID, CheckErrorCode.STEP_ID_IN_USE);
			}
		}
		unusedSteps(invoker.config(), steps, errors);
	}

	private static void unusedSteps(List<ConfigItem> items, List<Operation> steps, RuleErrors errors) {
		Set<String> unused = new HashSet<>();
		for (Operation step : steps) {
			unused.add(step.id());
		}
		for (ConfigItem item : items) {
			if (ItemKind.of(item) != ItemKind.STEP) {
				continue;
			}
			if (!(StepReference.read(item.value()) instanceof StepReference.Found found)) {
				return;
			}
			unused.remove(found.reference().stepId());
		}
		for (Operation step : steps) {
			if (unused.contains(step.id())) {
				errors.add(step, CheckErrorCode.UNUSED_STEP);
			}
		}
	}

}
