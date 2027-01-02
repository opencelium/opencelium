package io.opencelium.core.monitoring;

public enum WaitReason {

	BROKER_NOT_REACHABLE("broker-not-reachable"),

	NO_WORKER("no-worker"),

	NO_FREE_PLACE("no-free-place");

	private final String code;

	WaitReason(String code) {
		this.code = code;
	}

	public String code() {
		return code;
	}

}
