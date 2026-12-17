package io.opencelium.execution.authentication;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.StepReference;
import io.opencelium.execution.request.RequestOutcome;

/**
 * The lifetime of a step item as its invoker gives it: a number of seconds in the invoker, or a step reference to the
 * response of the step of the item. The seconds are the time that the value of the item stays valid from the full
 * response of its step.
 */
sealed interface ItemLifetime {

	/** The largest number of seconds of a lifetime. */
	int MAX_SECONDS = Integer.MAX_VALUE;

	/**
	 * The lifetime of a step item.
	 *
	 * @param item   the item; its {@code lifetime} is an {@link Integer} for a whole number, else a text such as a step
	 *               reference
	 * @param stepId the ID of the step of the item
	 * @return the lifetime; nothing for an item without one, and for a lifetime that the invoker check refuses: a number
	 *         below 1, a text that is no step reference, a step reference to another step
	 */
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

	/**
	 * @param outcome the outcome of the request of the step
	 * @return the number of seconds from 1 to 2147483647; nothing when the response gives no whole number in that range
	 */
	OptionalInt secondsIn(RequestOutcome outcome);

	/**
	 * A fixed number of seconds.
	 *
	 * @param seconds the number of seconds, from 1
	 */
	record Seconds(int seconds) implements ItemLifetime {

		@Override
		public OptionalInt secondsIn(RequestOutcome outcome) {
			return OptionalInt.of(seconds);
		}

	}

	/**
	 * The number of seconds that the response of the step gives.
	 *
	 * @param path the path of the step reference in the response of the step
	 */
	record FromResponse(InvokerPath path) implements ItemLifetime {

		/**
		 * The text of the path must be a whole number from 1 to 2147483647, written with digits only and without a 0 at
		 * the start, as the invoker format writes a lifetime. A number with a fraction, an exponent or a sign, a text,
		 * and a response without the value give no lifetime, and so the value is used and not kept.
		 */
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
