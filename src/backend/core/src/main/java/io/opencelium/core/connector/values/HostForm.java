package io.opencelium.core.connector.values;

import io.opencelium.execution.request.MarkedAddress;

/// The fixed text of the host and the port of a URL, with 1 mark for each place of the value that changes. The length of
/// this value does not count, and a port that comes only from it does not either.
record HostForm(String text) {

	static HostForm of(MarkedAddress address) {
		return new HostForm(withoutAPortOfTheValue(placesOf(address.markedHost())));
	}

	boolean hasAnotherValue() {
		return text.indexOf(AddressTexts.OTHER_VALUE) >= 0;
	}

	/// A user part or a scheme in the value starts a place before the host, so the host can start without the mark for a
	/// start.
	private static String placesOf(String markedHost) {
		StringBuilder places = new StringBuilder();
		boolean inAPlace = false;
		for (int i = 0; i < markedHost.length(); i++) {
			char character = markedHost.charAt(i);
			boolean starts = character == AddressTexts.START_OF_THE_NEW_VALUE;
			boolean ofTheValue = starts || character == AddressTexts.NEW_VALUE;
			if (starts || !ofTheValue || !inAPlace) {
				places.append(ofTheValue ? AddressTexts.NEW_VALUE : character);
			}
			inAPlace = ofTheValue;
		}
		return places.toString();
	}

	private static String withoutAPortOfTheValue(String places) {
		int end = places.length();
		while (end > 0 && places.charAt(end - 1) == AddressTexts.NEW_VALUE) {
			end--;
		}
		return end > 0 && places.charAt(end - 1) == ':' ? places.substring(0, end - 1) : places;
	}

	/// Without the text, which can have an own text of a connector: a log line can show the text of a record.
	@Override
	public String toString() {
		return "HostForm[text=" + text.length() + "]";
	}

}
