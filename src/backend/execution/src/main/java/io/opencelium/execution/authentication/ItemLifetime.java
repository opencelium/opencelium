package io.opencelium.execution.authentication;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.StepReference;
import io.opencelium.execution.request.RequestOutcome;

sealed interface ItemLifetime {

	int MAX_SECONDS = Integer.MAX_VALUE;

	static Optional<ItemLifetime> of(ConfigItem item, String stepId) {
		Objects.requireNonNull(stepId, "stepId");
		if (item.lifetime() instanceof Integer seconds) {
			return seconds >= 1 ? Optional.of(new Seconds(seconds)) : Optional.empty();
		}
		if (item.lifetime() instanceof String text && StepReference.read(text) instanceof StepReference.Found found
				&& found.reference().stepId().equals(stepId)) {
			return Optional.of(new FromResponse(found.reference().path()));
		}
		return Optional.empty();
	}

	OptionalInt secondsIn(RequestOutcome outcome);

	record Seconds(int seconds) implements ItemLifetime {

		@Override
		public OptionalInt secondsIn(RequestOutcome outcome) {
			return OptionalInt.of(seconds);
		}

	}

	record FromResponse(InvokerPath path) implements ItemLifetime {

		@Override
		public OptionalInt secondsIn(RequestOutcome outcome) {
			String text = outcome.values().get(path);
			if (text == null || text.isEmpty() || text.length() > String.valueOf(MAX_SECONDS).length()
					|| text.charAt(0) == '0') {
				return OptionalInt.empty();
			}
			for (int i = 0; i < text.length(); i++) {
				if (text.charAt(i) < '0' || text.charAt(i) > '9') {
					return OptionalInt.empty();
				}
			}
			long seconds = Long.parseLong(text);
			return seconds <= MAX_SECONDS ? OptionalInt.of((int) seconds) : OptionalInt.empty();
		}

	}

}
