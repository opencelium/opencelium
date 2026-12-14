package io.opencelium.core.invoker.legacy;

import java.util.List;

import io.opencelium.core.invoker.model.InvokerWarning;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The result of the conversion of an old invoker file: the element tree of the converted invoker and the conversion
 * warnings, or the result of a conversion that stopped at its size limit. A conversion that stopped has no invoker and
 * no warning: the warnings before the stop would depend on the order of the file.
 *
 * @param invoker  the root element of the converted invoker, an invoker of format version 1; each element has the line
 *                 number of its old part; {@code null} when the conversion is too large
 * @param warnings the conversion warnings, each with the line number and the element path of its old part; at most
 *                 {@value #MAX_WARNINGS}, the first ones in the order of the file; none when the conversion is too large
 * @param tooLarge {@code true} when the bytes that the converter adds to the XML form passed the size limit of the
 *                 conversion: the converter stopped, and the XML form of the converted invoker is larger than the limit
 * @param changes  what the second pass of the conversion still has to decide with the rules of the check, in the order
 *                 of the file: the old test operation that became an authentication step, and each pagination that the
 *                 converter kept; empty when the converted invoker needs no second pass
 */
public record Conversion(XmlElement invoker, List<InvokerWarning> warnings, boolean tooLarge, List<Change> changes) {

	/** The largest number of conversion warnings of 1 file. */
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

	/** @return the conversion that made the converted invoker */
	static Conversion of(XmlElement invoker, List<InvokerWarning> warnings, List<Change> changes) {
		return new Conversion(invoker, warnings, false, changes);
	}

	/** @return the conversion that stopped at its size limit, without an invoker and without a warning */
	static Conversion stoppedAtLimit() {
		return new Conversion(null, List.of(), true, List.of());
	}

	/**
	 * A part of the converted invoker whose conversion needs the rules of the check. The first pass of the conversion
	 * cannot apply the rule, so it records the part with the place that its warning has in the order of the file, and
	 * the second pass decides.
	 */
	public sealed interface Change permits TestOperationChange, PaginationChange {

		/** @return the line number of the old part that the warning of the second pass is about */
		int line();

		/** @return the element path of that old part */
		String path();

		/**
		 * @return the number of warnings that come before the warning of the part in the order of the file; when it is
		 *         {@value Conversion#MAX_WARNINGS}, the warning is not among the first {@value Conversion#MAX_WARNINGS}
		 *         and the second pass gives none
		 */
		int warningIndex();

	}

	/**
	 * The old test operation that became an authentication step. The converted invoker has no test operation for it,
	 * because the choice of another operation needs the rules of the check, which the second pass of the conversion
	 * asks. The warning for the old test operation is not in the warnings yet, and the second pass gives it its code.
	 *
	 * @param line         the line number of the old operation
	 * @param path         the element path of the old operation
	 * @param warningIndex the number of warnings that come before the warning of the old operation in the order of the
	 *                     file
	 */
	public record TestOperationChange(int line, String path, int warningIndex) implements Change {

	}

	/**
	 * The pagination of a converted operation. The converter made it from an old {@code pagination}, and the second
	 * pass removes it when it breaks a rule of the pagination, which the rules of the check decide. The warning
	 * {@code pagination-removed} for the old {@code pagination} is not in the warnings yet.
	 *
	 * @param operationId  the ID of the converted operation that has the pagination
	 * @param line         the line number of the old {@code pagination}
	 * @param path         the element path of the old {@code pagination}
	 * @param warningIndex the number of warnings that come before the warning of the old {@code pagination} in the
	 *                     order of the file
	 */
	public record PaginationChange(String operationId, int line, String path, int warningIndex) implements Change {

	}

}
