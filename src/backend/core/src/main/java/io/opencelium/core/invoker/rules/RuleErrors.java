package io.opencelium.core.invoker.rules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;

import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.LocatedInvoker;
import io.opencelium.core.invoker.model.XmlElement;

final class RuleErrors {

	private final LocatedInvoker model;

	private final int limit;

	/**
	 * Only the first errors of the file, the last one of them at the head: a file can have more than a million errors,
	 * and the rule sets do not report them in the order of the file.
	 */
	private final PriorityQueue<Reported> kept;

	private long reports;

	RuleErrors(LocatedInvoker model, int limit) {
		if (limit < 1) {
			throw new IllegalArgumentException("The limit must be at least 1.");
		}
		this.model = model;
		this.limit = limit;
		this.kept = new PriorityQueue<>(limit + 1, byFileOrder().reversed());
	}

	void add(Object part, CheckErrorCode code) {
		add(part, null, code);
	}

	/**
	 * {@code attribute} must be a name that the rule writes itself: the path of an error goes to the response and to
	 * the log, and a value of the file can be a credential.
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

	List<Reported> inFileOrder() {
		List<Reported> errors = new ArrayList<>(kept);
		errors.sort(byFileOrder());
		return errors;
	}

	private static Comparator<Reported> byFileOrder() {
		return Comparator.comparingInt((Reported error) -> error.element().order())
			.thenComparingLong(Reported::sequence);
	}

	record Reported(XmlElement element, String attribute, CheckErrorCode code, long sequence) {

	}

}
