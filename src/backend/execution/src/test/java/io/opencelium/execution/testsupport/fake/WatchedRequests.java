package io.opencelium.execution.testsupport.fake;

import java.util.function.Consumer;

import com.github.tomakehurst.wiremock.extension.Parameters;
import com.github.tomakehurst.wiremock.extension.ServeEventListener;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;

/// Shows a test each request at a WireMock server while it is open.
public final class WatchedRequests implements ServeEventListener {

	private volatile Consumer<String> work = _ -> {
	};

	/// The work gets the method and the URL, for example `GET /items?startAt=2`. The answer goes out only after the work,
	/// which occurs on a thread of the server.
	public void during(Consumer<String> work) {
		this.work = work;
	}

	public void forget() {
		during(_ -> {
		});
	}

	@Override
	public void beforeResponseSent(ServeEvent serveEvent, Parameters parameters) {
		work.accept(serveEvent.getRequest().getMethod() + " " + serveEvent.getRequest().getUrl());
	}

	@Override
	public String getName() {
		return "watched-requests";
	}

}
