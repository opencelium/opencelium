package io.opencelium.execution.ocel;

/** A text in an answer is only data: it must never be read again as a reference or as a placeholder. */
public interface RunValues {

	/**
	 * The same question must always get an equal answer, because a calculation can start again. An interrupt during a
	 * wait must end the method with a {@code CancellationException}, and the thread must keep its interrupt flag.
	 */
	ValueAnswer answer(ValueQuestion question);

}
