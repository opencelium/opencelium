package io.opencelium.execution.request;

import java.util.Objects;

/// `markedHost` is the text of the host and the port in the URL, with a mark of the caller in place of each character
/// that a public value gives. The `:` before the port never has a mark, so that a reader can see which marks are in the
/// host. A `:` of an IPv6 address can have one.
public record MarkedAddress(RequestAddress address, String markedHost) {

	public MarkedAddress {
		Objects.requireNonNull(address, "address");
		Objects.requireNonNull(markedHost, "markedHost");
	}

	/// Without the 2 texts, which can have a value of a connector: a log line can show the text of a record.
	@Override
	public String toString() {
		return "MarkedAddress[markedHost=" + markedHost.length() + "]";
	}

}
