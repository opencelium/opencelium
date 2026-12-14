package io.opencelium.core.invoker.rules;

import java.util.HashSet;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Operation;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.StepReference;

/**
 * The rules of the text of a step item, a private item whose text has a step reference {@code {#stepId.path}}. The
 * text of a step item is its step reference and no other character, and the reference ends at the brace that closes
 * its opening brace, as {@link StepReference#read(String)} reads it. Each step item has 1 error at most:
 * <ul>
 * <li>{@link CheckErrorCode#EXTRA_STEP_ITEM_TEXT} when the text has more text before the reference or after its
 * closing brace. It decides the result, whatever the reference holds.</li>
 * <li>{@link CheckErrorCode#INVALID_STEP_REFERENCE} when the reference has no closing brace, no step ID or no
 * path.</li>
 * <li>{@link CheckErrorCode#INVALID_PATH} when the path is outside the path dialect.</li>
 * <li>{@link CheckErrorCode#UNKNOWN_STEP} when the step ID is the ID of no authentication step. The ID of an operation
 * in {@code operations} is no step ID.</li>
 * </ul>
 * The error is at the item. A step reference in a text of a request is the rule of {@link PlaceholderAndUrlRules}, and
 * the step reference in a {@code lifetime} is the rule of {@link ItemKindRules}. The rule set reads each text once.
 */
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
