package io.opencelium.core.invoker.rules;

import java.util.HashSet;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.StepReference;

final class StepReferenceRules implements RuleSet {

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		Set<String> stepIds = new HashSet<>();
		if (invoker.authentication() != null) {
			for (Operation step : invoker.authentication()) {
				stepIds.add(step.id());
			}
		}
		for (ConfigItem item : invoker.config()) {
			if (ItemKind.of(item) == ItemKind.STEP) {
				examine(item, stepIds, errors);
			}
		}
	}

	private static void examine(ConfigItem step, Set<String> stepIds, RuleErrors errors) {
		switch (StepReference.read(step.value())) {
			case StepReference.Found found -> {
				if (!stepIds.contains(found.reference().stepId())) {
					errors.add(step, CheckErrorCode.UNKNOWN_STEP);
				}
			}
			case StepReference.Incorrect _ -> errors.add(step, CheckErrorCode.INVALID_STEP_REFERENCE);
			case StepReference.IncorrectPath _ -> errors.add(step, CheckErrorCode.INVALID_PATH);
			case StepReference.ExtraText _ -> errors.add(step, CheckErrorCode.EXTRA_STEP_ITEM_TEXT);
		}
	}

}
