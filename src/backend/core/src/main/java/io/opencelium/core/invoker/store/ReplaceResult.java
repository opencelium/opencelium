package io.opencelium.core.invoker.store;

public sealed interface ReplaceResult {

	record Replaced(long revision) implements ReplaceResult {

	}

	/** Also for an OpenCelium user without an access level on the invoker. */
	record UnknownKey() implements ReplaceResult {

	}

	record OtherRevision() implements ReplaceResult {

	}

	record NameInUse() implements ReplaceResult {

	}

}
