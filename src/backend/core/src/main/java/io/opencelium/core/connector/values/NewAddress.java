package io.opencelium.core.connector.values;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.execution.request.MarkedAddress;
import io.opencelium.execution.request.RequestAddress;

/// `accepted` has the accepted addresses after the acceptance of a new value, and `waits` tells if a request still has
/// another address then.
public record NewAddress(List<String> accepted, boolean waits) {

	public NewAddress {
		accepted = List.copyOf(accepted);
	}

	/// The old and the new address must be of the same request: an editor of the invoker can add a request to an own
	/// server, and its new address must not get in with the one of another request.
	static NewAddress of(List<String> accepted, List<String> urlFingerprints, List<String> requestUrls,
			List<ConfigItem> config, AddressTexts textsBefore, AddressTexts textsAfter) {
		List<Optional<MarkedAddress>> before = RequestAddress.ofEach(requestUrls, config, textsBefore.texts(),
				textsBefore.marks());
		List<Optional<MarkedAddress>> after = RequestAddress.ofEach(requestUrls, config, textsAfter.texts(),
				textsAfter.marks());
		// Not Set.copyOf: it is very slow with many hosts of 1 hash code, which an OpenCelium user can choose.
		Set<String> stored = new HashSet<>(accepted);
		Set<String> acceptedUrls = new HashSet<>(urlFingerprints);
		Set<String> ofTheRequests = new HashSet<>();
		after.forEach(found -> found.ifPresent(address -> ofTheRequests.add(address.address().text())));
		Set<String> changed = new LinkedHashSet<>(accepted);
		for (int request = 0; request < requestUrls.size(); request++) {
			if (before.get(request).isEmpty() || after.get(request).isEmpty()) {
				continue;
			}
			MarkedAddress oldAddress = before.get(request).get();
			MarkedAddress newAddress = after.get(request).get();
			HostForm oldForm = HostForm.of(oldAddress);
			String oldText = oldAddress.address().text();
			if (stored.contains(oldText) && onlyTheValueChangesTheHost(oldForm, HostForm.of(newAddress))
					&& acceptedUrls.contains(UrlFingerprints.of(requestUrls.get(request), oldForm))) {
				if (!ofTheRequests.contains(oldText)) {
					changed.remove(oldText);
				}
				changed.add(newAddress.address().text());
			}
		}
		return new NewAddress(List.copyOf(changed), !changed.containsAll(ofTheRequests));
	}

	public boolean waitsWithoutAcceptance(List<String> stored) {
		return waits || AcceptedAddresses.isNew(stored, accepted);
	}

	/// An editor of the invoker or of another global variable can write an own host next to the value. An old value with
	/// a path or a user part keeps this text out of the host, and with the new value the request goes to that host.
	private static boolean onlyTheValueChangesTheHost(HostForm oldForm, HostForm newForm) {
		return !oldForm.hasAnotherValue() && oldForm.equals(newForm);
	}

	/// Without the addresses, which can have a private value: a log line can show the text of a record.
	@Override
	public String toString() {
		return "NewAddress[accepted=" + accepted.size() + ", waits=" + waits + "]";
	}

}
