package io.opencelium.core.invoker.store;

/**
 * The result of the conditional replace of the parts of an invoker with a revision number. Each result tells what the
 * replace did, so that the caller gives each of them its own response and never finds the cause in the data again.
 */
public sealed interface ReplaceResult {

	/**
	 * The stored invoker had the revision number, and the replace kept the new parts.
	 *
	 * @param revision the revision number of the replaced invoker: 1 more than the revision number that the replace
	 *                 needed
	 */
	record Replaced(long revision) implements ReplaceResult {

	}

	/** No invoker of the OpenCelium user has the invoker key: it is gone, or another owner has it. */
	record UnknownKey() implements ReplaceResult {

	}

	/** The invoker has another revision number, for example after another change or an upload with replace. */
	record OtherRevision() implements ReplaceResult {

	}

	/** Another invoker of the OpenCelium user has the invoker name of the new parts, not case-sensitive. */
	record NameInUse() implements ReplaceResult {

	}

}
