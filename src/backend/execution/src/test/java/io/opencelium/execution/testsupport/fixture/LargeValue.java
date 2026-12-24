package io.opencelium.execution.testsupport.fixture;

import java.util.AbstractList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * A JSON list of 2 texts whose evaluation a test controls. {@code EvaluationThreads.jsonText(Object, PathLimits)} reads
 * the texts one after the other on the thread of the evaluation:
 * <ol>
 * <li>With the first text, the evaluation uses the memory that the test gives. So an evaluation that has only a small
 * part of the memory stops there, and each start of the evaluation comes here.</li>
 * <li>Only an evaluation with sufficient memory gets to the second text. It keeps its thread and its memory there until
 * the test lets it end, also when the thread is interrupted, as an evaluation does between 2 checks of its limits.</li>
 * </ol>
 */
public final class LargeValue extends AbstractList<String> {

	/** The evaluation writes a text of this length in some parts, and it checks its limits at each part. */
	private static final String LONG_TEXT = "x".repeat(10_000);

	/** The JSON text of the value. */
	public static final String JSON = "[\"" + LONG_TEXT + "\",\"end\"]";

	private final Runnable atEachStart;

	private final Runnable atTheEnd;

	private final CountDownLatch hasMemory = new CountDownLatch(1);

	private final CountDownLatch mayEnd = new CountDownLatch(1);

	/** @param atEachStart uses the memory of the evaluation, on its thread */
	public LargeValue(Runnable atEachStart) {
		this(atEachStart, () -> {
		});
	}

	/**
	 * @param atEachStart uses the memory of the evaluation, on its thread
	 * @param atTheEnd    does the last step of the evaluation that has the memory, after {@link #letItEnd()}. It can throw
	 *                    an exception.
	 */
	public LargeValue(Runnable atEachStart, Runnable atTheEnd) {
		this.atEachStart = atEachStart;
		this.atTheEnd = atTheEnd;
	}

	/** Lets the evaluation end, now or as soon as it has the memory. */
	public LargeValue letItEnd() {
		mayEnd.countDown();
		return this;
	}

	/** @return {@code true} when an evaluation has the memory, at the latest after this time */
	public boolean hasMemoryWithin(long milliseconds) throws InterruptedException {
		return hasMemory.await(milliseconds, TimeUnit.MILLISECONDS);
	}

	@Override
	public String get(int index) {
		return switch (index) {
			case 0 -> {
				atEachStart.run();
				yield LONG_TEXT;
			}
			case 1 -> {
				hasMemory.countDown();
				waitForTheTest();
				atTheEnd.run();
				yield "end";
			}
			default -> throw new IndexOutOfBoundsException(index);
		};
	}

	@Override
	public int size() {
		return 2;
	}

	private void waitForTheTest() {
		boolean interrupted = false;
		while (true) {
			try {
				mayEnd.await();
				break;
			}
			catch (InterruptedException stopped) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}

}
