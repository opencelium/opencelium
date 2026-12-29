package io.opencelium.core.invoker.rules;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.StepReference;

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
				// The step of this item is not known until the user repairs the text, so each step can be the one that
				// it uses.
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
