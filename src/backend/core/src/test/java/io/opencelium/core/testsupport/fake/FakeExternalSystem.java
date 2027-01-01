package io.opencelium.core.testsupport.fake;

import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.common.Notifier;
import com.github.tomakehurst.wiremock.core.Options;
import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;

/**
 * The external system of a connector test: a WireMock server on a free port of 127.0.0.1, with its record of each
 * request. The server writes nothing to the output, so the output that a test captures holds only the lines of the
 * application. The same server has 2 addresses: {@code http://127.0.0.1:<port>} and {@code http://localhost:<port>}, so
 * a test can give a connector a new address of the same server. The server also has a free HTTPS port with the same
 * answers. Its TLS certificate is the self-signed certificate that WireMock has, so the test resources hold no key
 * store.
 * <p>
 * A test can hold the answers of the server until it releases them, so that it can act while core waits for an
 * answer. It can also hold and release only the answers of 1 path, so that 2 requests at the same time end in the order
 * of the test. The record of a request is complete before the hold. A hold ends after {@value #HOLD_LIMIT_SECONDS} seconds
 * at the latest, so a test that does not release it cannot stop the build.
 */
public final class FakeExternalSystem implements AutoCloseable {

	/** The longest hold of an answer. */
	private static final long HOLD_LIMIT_SECONDS = 30;

	private final Hold hold = new Hold();

	private final WireMockServer server;

	/** Starts the server on a free HTTP port and a free HTTPS port of the loopback address, without a hold. */
	public FakeExternalSystem() {
		this(Options.DEFAULT_CONTAINER_THREADS);
	}

	/**
	 * Starts the server as {@link #FakeExternalSystem()} does.
	 *
	 * @param threads the threads of the server: each held answer needs 1, and the server needs some for itself
	 */
	public FakeExternalSystem(int threads) {
		server = new WireMockServer(options().bindAddress("127.0.0.1").dynamicPort().dynamicHttpsPort()
			.containerThreads(threads).notifier(new Silent()).extensions(hold));
		server.start();
	}

	/** Holds each answer of the server from now until {@link #release()}. */
	public void holdAnswers() {
		hold.arm();
	}

	/**
	 * Holds each answer to a request with the path from now until {@link #releaseAnswersTo} or {@link #release()}. The answers
	 * of the other paths come at once.
	 *
	 * @param path the path of the request URL without the query, for example {@code /tickets}
	 */
	public void holdAnswersTo(String path) {
		hold.arm(path);
	}

	/** Sends each held answer of the path. The answers of the other paths stay held. */
	public void releaseAnswersTo(String path) {
		hold.release(path);
	}

	/**
	 * Holds no later answer of the path. The answers that are held now stay held until {@link #release()}, so the process that
	 * waits for one of them does not go on, while the next process gets its answer.
	 */
	public void holdNoLaterAnswerTo(String path) {
		hold.keep(path);
	}

	/** The number of the requests with the path, which has no query, since the last reset of the server. */
	public int numberOfRequestsTo(String path) {
		return server.findAll(anyRequestedFor(urlPathEqualTo(path))).size();
	}

	/** Sends each held answer and holds no answer after it. Without a hold, nothing changes. */
	public void release() {
		hold.release();
	}

	/** @return the server, to give its answers and to read its record of the requests */
	public WireMockServer server() {
		return server;
	}

	/** @return the URL of the server without a path, {@code http://127.0.0.1:<port>}, which is also its address */
	public String url() {
		return "http://127.0.0.1:" + server.port();
	}

	/**
	 * @return the URL of the same server with the host name {@code localhost}, {@code http://localhost:<port>}: another
	 *         address than {@link #url()}
	 */
	public String localhostUrl() {
		return "http://localhost:" + server.port();
	}

	/**
	 * @return the URL of the HTTPS port of the server without a path, {@code https://127.0.0.1:<port>}, which is also
	 *         its address. The TLS certificate of the port is self-signed for the name {@code Tom Akehurst}: no trust
	 *         store accepts it, and it does not name the host {@code 127.0.0.1}.
	 */
	public String httpsUrl() {
		return "https://127.0.0.1:" + server.httpsPort();
	}

	/** Releases a hold and stops the server. */
	@Override
	public void close() {
		hold.release();
		server.stop();
	}

	/** Waits before each answer while a test holds the answers, at most {@value #HOLD_LIMIT_SECONDS} seconds. */
	private static final class Hold implements ServeEventListener {

		private final AtomicReference<CountDownLatch> latch = new AtomicReference<>();

		private final Map<String, CountDownLatch> latches = new ConcurrentHashMap<>();

		private final Queue<CountDownLatch> kept = new ConcurrentLinkedQueue<>();

		void arm() {
			latch.set(new CountDownLatch(1));
		}

		void arm(String path) {
			latches.put(path, new CountDownLatch(1));
		}

		void release(String path) {
			CountDownLatch held = latches.remove(path);
			if (held != null) {
				held.countDown();
			}
		}

		void release() {
			CountDownLatch held = latch.getAndSet(null);
			if (held != null) {
				held.countDown();
			}
			List.copyOf(latches.keySet()).forEach(this::release);
			for (CountDownLatch latch = kept.poll(); latch != null; latch = kept.poll()) {
				latch.countDown();
			}
		}

		void keep(String path) {
			CountDownLatch held = latches.remove(path);
			if (held != null) {
				kept.add(held);
			}
		}

		@Override
		public void beforeResponseSent(ServeEvent serveEvent, Parameters parameters) {
			CountDownLatch held = latch.get();
			CountDownLatch heldPath = latches.get(serveEvent.getRequest().getUrl().split("\\?", 2)[0]);
			try {
				if (held != null) {
					held.await(HOLD_LIMIT_SECONDS, TimeUnit.SECONDS);
				}
				if (heldPath != null) {
					heldPath.await(HOLD_LIMIT_SECONDS, TimeUnit.SECONDS);
				}
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}

		@Override
		public String getName() {
			return "hold";
		}

	}

	/** A notifier without output: the server can write the headers of a request in a message. */
	private static final class Silent implements Notifier {

		@Override
		public void info(String message) {
		}

		@Override
		public void error(String message) {
		}

		@Override
		public void error(String message, Throwable cause) {
		}

	}

}
