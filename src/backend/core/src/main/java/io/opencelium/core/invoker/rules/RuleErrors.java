package io.opencelium.core.invoker.rules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;

import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The errors that the rule sets of 1 file report against the parts of the invoker model. A rule set gives each error at
 * once, with the part that breaks the rule, and keeps none. The collector keeps only the first errors of the file, as
 * many as the limit says, in the order of the file: it drops an error that comes after the kept ones at once, and it
 * replaces the kept error that is the last in the file when an earlier one comes. So its memory never grows with the
 * number of errors, and a file with millions of errors costs no more than a file with {@code limit} errors. The order
 * is the order of the start tags of the elements that the parts come from, not the order of the reports, because a rule
 * set can walk the model in another order than the file has, for example when the config comes after the operations.
 * Errors of 1 element have the order of their reports.
 * <p>
 * An error holds no value of the file: only the element, the name of an attribute that a rule gives as a literal, and
 * the error code. The line and the path of the element are found for the kept errors only, after the rule sets have
 * run. A collector is for 1 check and 1 thread.
 */
final class RuleErrors {

	private final LocatedInvoker model;

	private final int limit;

	/** The kept errors, the one that is last in the file first, so that it is the first to go. */
	private final PriorityQueue<Reported> kept;

	private long reports;

	/**
	 * @param model the model whose parts the rule sets report
	 * @param limit the largest number of errors to keep, at least 1
	 */
	RuleErrors(LocatedInvoker model, int limit) {
		if (limit < 1) {
			throw new IllegalArgumentException("The limit must be at least 1.");
		}
		this.model = model;
		this.limit = limit;
		this.kept = new PriorityQueue<>(limit + 1, byFileOrder().reversed());
	}

	/**
	 * Reports an error of a part as a whole, for example of its text.
	 *
	 * @param part a record of the invoker model that the model builder made, found by identity, or
	 *             {@link LocatedInvoker#OPERATIONS}
	 * @param code the error code
	 */
	void add(Object part, CheckErrorCode code) {
		add(part, null, code);
	}

	/**
	 * Reports an error of a part, and of 1 attribute of it when the name is given.
	 *
	 * @param part      a record of the invoker model that the model builder made, found by identity, or
	 *                  {@link LocatedInvoker#OPERATIONS}
	 * @param attribute the name of the attribute that breaks the rule; {@code null} for the part as a whole
	 * @param code      the error code
	 */
	void add(Object part, String attribute, CheckErrorCode code) {
		Objects.requireNonNull(code, "code");
		XmlElement element = model.originOf(part);
		long sequence = reports++;
		if (kept.size() == limit) {
			if (element.order() >= kept.peek().element().order()) {
				return;
			}
			kept.poll();
		}
		kept.add(new Reported(element, attribute, code, sequence));
	}

	/** @return the kept errors in the order of the file; at most the limit */
	List<Reported> inFileOrder() {
		List<Reported> errors = new ArrayList<>(kept);
		errors.sort(byFileOrder());
		return errors;
	}

	private static Comparator<Reported> byFileOrder() {
		return Comparator.comparingInt((Reported error) -> error.element().order())
			.thenComparingLong(Reported::sequence);
	}

	/**
	 * A reported error: where it is and what it is.
	 *
	 * @param element   the element that the part of the model comes from
	 * @param attribute the name of the attribute that breaks the rule; {@code null} for the element as a whole
	 * @param code      the error code
	 * @param sequence  the number of the report among the reports of the file, from 0
	 */
	record Reported(XmlElement element, String attribute, CheckErrorCode code, long sequence) {

	}

}
