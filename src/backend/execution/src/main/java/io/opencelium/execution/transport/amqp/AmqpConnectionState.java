package io.opencelium.execution.transport.amqp;

public enum AmqpConnectionState {

	NOT_SET("not-set"),

	CONNECTED("connected"),

	NOT_REACHABLE("not-reachable"),

	LOGIN_REFUSED("login-refused"),

	CERTIFICATE_REFUSED("certificate-refused");

	private final String code;

	AmqpConnectionState(String code) {
		this.code = code;
	}

	public String code() {
		return code;
	}

}
