package io.opencelium.core.connector.values;

import java.util.List;

/// What a connector stores when its owner accepts the requests of the invoker as they are now.
public record Acceptance(List<String> addresses, List<String> urlFingerprints) {

	public Acceptance {
		addresses = List.copyOf(addresses);
		urlFingerprints = List.copyOf(urlFingerprints);
	}

	/// Without the addresses, which can have a private value: a log line can show the text of a record.
	@Override
	public String toString() {
		return "Acceptance[addresses=" + addresses.size() + ", urlFingerprints=" + urlFingerprints.size() + "]";
	}

}
