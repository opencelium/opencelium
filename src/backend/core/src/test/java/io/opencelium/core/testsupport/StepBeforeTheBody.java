package io.opencelium.core.testsupport;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/**
 * A request body that arrives late: a test gives a step, and the step runs 1 time, directly before the application gets
 * the first byte of the body of the next request that reads one. Thus the step runs after the checks that core makes
 * before it reads the body, for example the method security. The step can send requests of its own: it runs on another
 * thread, so the login of the late request stays as it is. A test class imports this filter as a bean.
 */
public final class StepBeforeTheBody implements Filter {

	private final AtomicReference<Runnable> step = new AtomicReference<>();

	/** @param next the step of the next request with a body; it replaces a step that did not run */
	public void set(Runnable next) {
		step.set(next);
	}

	/** Removes a step that did not run, so that it does not run in another test. */
	public void clear() {
		step.set(null);
	}

	/** @return {@code true} when a step still waits for a body */
	public boolean isWaiting() {
		return step.get() != null;
	}

	@Override
	public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
			throws IOException, ServletException {
		chain.doFilter(new LateBody((HttpServletRequest) request), response);
	}

	private void run() {
		Runnable now = step.getAndSet(null);
		if (now != null) {
			CompletableFuture.runAsync(now).join();
		}
	}

	private final class LateBody extends HttpServletRequestWrapper {

		LateBody(HttpServletRequest request) {
			super(request);
		}

		@Override
		public ServletInputStream getInputStream() throws IOException {
			ServletInputStream body = super.getInputStream();
			return new ServletInputStream() {

				@Override
				public int read() throws IOException {
					run();
					return body.read();
				}

				@Override
				public boolean isFinished() {
					return body.isFinished();
				}

				@Override
				public boolean isReady() {
					return body.isReady();
				}

				@Override
				public void setReadListener(ReadListener listener) {
					body.setReadListener(listener);
				}

			};
		}

	}

}
