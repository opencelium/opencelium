package io.opencelium.core.testsupport;

import java.util.concurrent.CountDownLatch;

/// Holds the thread of a step that does not end at an interrupt, as when core waits for its open starts. The test must
/// open the latch, also when it fails.
public final class UninterruptibleWait {

	private UninterruptibleWait() {
	}

	public static void until(CountDownLatch opened) {
		boolean interrupted = false;
		while (opened.getCount() > 0) {
			try {
				opened.await();
			}
			catch (InterruptedException _) {
				interrupted = true;
			}
		}
		if (interrupted) {
			Thread.currentThread().interrupt();
		}
	}

}
