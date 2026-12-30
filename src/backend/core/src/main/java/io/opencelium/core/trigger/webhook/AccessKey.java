package io.opencelium.core.trigger.webhook;

record AccessKey(String text) {

	static AccessKey make() {
		throw new UnsupportedOperationException();
	}

	String hash() {
		throw new UnsupportedOperationException();
	}

}
