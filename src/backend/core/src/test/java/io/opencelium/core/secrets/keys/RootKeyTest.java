package io.opencelium.core.secrets.keys;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import static io.opencelium.core.secrets.keys.RootKey.INITIAL_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class RootKeyTest {

	@Test
	void toStringShowsTheKeyIdOnly() {
		assertThat(new RootKey(INITIAL_ID, RootKeySource.ENV, new byte[32])).hasToString("RootKey[k-01]");
	}

	@Test
	void constructorRejectsKeysThatAreNot32Bytes() {
		assertThatIllegalArgumentException().isThrownBy(() -> new RootKey(INITIAL_ID, RootKeySource.ENV, new byte[16]))
				.withMessageContaining("32").withMessageContaining("16");
	}

	@Test
	void closeZeroesTheKeyAndMakesItUnusable() {
		byte[] material = new byte[32];
		material[0] = 7;
		var key = new RootKey(INITIAL_ID, RootKeySource.ENV, material);

		key.close();

		assertThat(material).containsOnly(0);
		assertThatIllegalStateException().isThrownBy(key::secretKey).withMessageContaining("closed");
	}

	@Test
	void secretKeyWaitsForACloseThatRuns() throws InterruptedException {
		var key = new RootKey(INITIAL_ID, RootKeySource.ENV, new byte[32]);

		assertWaitsForTheLockOf(key, key::secretKey);
	}

	@Test
	void closeWaitsForAReadOfTheKeyThatRuns() throws InterruptedException {
		var key = new RootKey(INITIAL_ID, RootKeySource.ENV, new byte[32]);

		assertWaitsForTheLockOf(key, key::close);
	}

	/** Without the lock, a read during a close can give a key that is partly zeroes. */
	private static void assertWaitsForTheLockOf(RootKey key, Runnable operation) throws InterruptedException {
		Thread other;
		synchronized (key) {
			other = Thread.ofPlatform().daemon().start(operation);
			long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
			while (other.isAlive() && other.getState() != Thread.State.BLOCKED && System.nanoTime() < end) {
				Thread.onSpinWait();
			}
			assertThat(other.getState()).as("the state of the operation while another thread holds the lock")
					.isEqualTo(Thread.State.BLOCKED);
		}
		assertThat(other.join(Duration.ofSeconds(10))).as("the operation ends after the lock is free").isTrue();
	}

}
