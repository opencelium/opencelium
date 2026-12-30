package io.opencelium.core.trigger.webhook;

public enum AccessKeyPlace {

	HEADER,

	LINK;

	public static final String HEADER_NAME = "X-Webhook-Access-Key";

}
