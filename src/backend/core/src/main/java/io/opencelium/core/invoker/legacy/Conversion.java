package io.opencelium.core.invoker.legacy;

import java.util.List;

import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.XmlElement;

public record Conversion(XmlElement invoker, List<InvokerWarning> warnings, boolean tooLarge, List<Change> changes) {

	public static final int MAX_WARNINGS = 100;

	public Conversion {
		warnings = List.copyOf(warnings);
		changes = List.copyOf(changes);
		if (warnings.size() > MAX_WARNINGS) {
			throw new IllegalArgumentException("A conversion has " + MAX_WARNINGS + " warnings or less.");
		}
		if (tooLarge == (invoker != null)) {
			throw new IllegalArgumentException("A conversion that is too large has no invoker; another one has it.");
		}
		if (!changes.isEmpty() && invoker == null) {
			throw new IllegalArgumentException("A conversion that is too large has nothing to change.");
		}
	}

	static Conversion of(XmlElement invoker, List<InvokerWarning> warnings, List<Change> changes) {
		return new Conversion(invoker, warnings, false, changes);
	}

	/** Without the warnings: the ones before the stop would depend on the order of the file. */
	static Conversion stoppedAtLimit() {
		return new Conversion(null, List.of(), true, List.of());
	}

	public sealed interface Change permits TestOperationChange, PaginationChange {

		int line();

		String path();

		/**
		 * Only the second pass can give the warning of a change. It goes to this index, before the warning that is
		 * there now.
		 */
		int warningIndex();

	}

	public record TestOperationChange(int line, String path, int warningIndex) implements Change {

	}

	public record PaginationChange(String operationId, int line, String path, int warningIndex) implements Change {

	}

}
