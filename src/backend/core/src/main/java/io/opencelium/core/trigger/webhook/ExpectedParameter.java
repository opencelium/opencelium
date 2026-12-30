package io.opencelium.core.trigger.webhook;

public record ExpectedParameter(ParameterPlace in, String path, ParameterType type, boolean required) {

	/// For example `body.$.ticket.id`.
	public String name() {
		return in.text() + "." + path;
	}

}
