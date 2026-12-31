package io.opencelium.execution.data;

import java.util.List;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.path.KeptBody;
import io.opencelium.execution.path.PathValue;
import io.opencelium.execution.path.PathValue.JsonText;

sealed interface KeptResult {

	record Single(PathValue value) implements KeptResult {

	}

	record DefinitePart(JsonText text, KeptBody body) implements KeptResult {

	}

	/** 1 value for each element of a list, and not the full list: the list can be large. */
	record EachElement(List<PathValue> values) implements KeptResult {

		public EachElement {
			values = List.copyOf(values);
		}

	}

	record None(MissingReason reason) implements KeptResult {

	}

	/** {@code plaintext} can need some time, so the caller must hold no lock. */
	record SecretVariable(Supplier<String> plaintext) implements KeptResult {

		/** Nothing of the operation: its own text can show the plaintext. */
		@Override
		public String toString() {
			return "SecretVariable[]";
		}

	}

	record SecretPart() implements KeptResult {

	}

	record EachRound(List<KeptResult> rounds) implements KeptResult {

		public EachRound {
			rounds = List.copyOf(rounds);
		}

	}

}
