package io.opencelium.core.testsupport.fake;

import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Phaser;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;

/**
 * The secret provider of the application with a gate on the reads of 1 secret, for a group of parallel requests. While
 * the gate is open, each read of that secret counts, and each request of the group that reads it waits at the gate
 * until each other request of the group read it too or ended without a read. Thus all the requests that reach the read
 * are inside it at the same time, and none goes on before each other request passed the steps before the read. The
 * reads run in the thread of the request, as MockMvc runs a request in the thread of its caller.
 * <p>
 * A read of another secret, each read while the gate is closed, and each store and delete go to the provider of the
 * application without a wait. A request that waits longer than the timeout goes on, so that a test cannot hang.
 */
public final class GatedSecretProvider implements SecretProvider {

	private final SecretProvider delegate;

	private final Duration timeout;

	private final AtomicInteger reads = new AtomicInteger();

	private final Set<Thread> arrived = ConcurrentHashMap.newKeySet();

	private volatile SecretReference watched;

	private volatile Phaser gate;

	/**
	 * @param delegate the secret provider of the application
	 * @param timeout  the longest wait of a read at the gate
	 */
	public GatedSecretProvider(SecretProvider delegate, Duration timeout) {
		this.delegate = Objects.requireNonNull(delegate, "delegate");
		this.timeout = Objects.requireNonNull(timeout, "timeout");
	}

	/**
	 * Opens the gate on the reads of the secret for a group of parallel requests, and counts its reads from 0.
	 *
	 * @param requests the number of requests of the group; each calls {@link #requestEnded()} when it ends
	 */
	public void openGate(SecretReference secret, int requests) {
		reads.set(0);
		arrived.clear();
		watched = Objects.requireNonNull(secret, "secret");
		gate = new Phaser(requests);
	}

	/**
	 * A request of the group ended, in its own thread. A request that did not read the secret leaves the gate, so that
	 * the requests at the gate do not wait for it.
	 */
	public void requestEnded() {
		Phaser current = gate;
		if (current != null && !arrived.contains(Thread.currentThread())) {
			current.arriveAndDeregister();
		}
	}

	/** Closes the gate: later reads of the secret neither count nor wait. */
	public void closeGate() {
		gate = null;
		watched = null;
	}

	/** The number of reads of the secret while the gate was open. */
	public int reads() {
		return reads.get();
	}

	@Override
	public SecretReference store(TenantId owner, byte[] plaintext) {
		return delegate.store(owner, plaintext);
	}

	@Override
	public byte[] read(SecretReference reference) {
		Phaser current = gate;
		if (current != null && reference.equals(watched)) {
			reads.incrementAndGet();
			if (current.getPhase() == 0 && arrived.add(Thread.currentThread())) {
				waitAtTheGate(current);
			}
		}
		return delegate.read(reference);
	}

	@Override
	public void delete(SecretReference reference) {
		delegate.delete(reference);
	}

	private void waitAtTheGate(Phaser current) {
		int phase = current.arrive();
		try {
			current.awaitAdvanceInterruptibly(phase, timeout.toMillis(), TimeUnit.MILLISECONDS);
		}
		catch (TimeoutException ex) {
			// A request of the group did not come: the read goes on, and the count of the reads shows what happened.
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("A read of the secret was interrupted at the gate.", ex);
		}
	}

}
