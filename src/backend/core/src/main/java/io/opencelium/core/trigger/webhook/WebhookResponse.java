package io.opencelium.core.trigger.webhook;

import java.util.List;
import java.util.Locale;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.trigger.shared.WorkflowOfATrigger;

@Schema(name = "Webhook", description = "The read form of a webhook. It never has the access key.")
record WebhookResponse(@Schema(description = "The webhook key.") String key,
		@Schema(description = "The workflow of the webhook.") WorkflowOfATrigger workflow,
		@Schema(description = "The webhook name.") String name,
		@Schema(description = "true when the webhook is on.") boolean enabled,
		@Schema(description = WebhookResponse.CALL_FORM_TEXT, allowableValues = { "link-and-key", "link-only" })
		String callForm,
		@Schema(description = "The expected parameters. An empty list when core examines no value of a call.")
		List<WebhookParameter> parameters,
		@Schema(description = "The path of a call of the webhook, without the access key.") String callPath,
		@Schema(description = "The access level of the OpenCelium user on the workflow: view, execute, edit, delete or"
				+ " admin.") String access) {

	static final String CALL_FORM_TEXT = "How another system calls the webhook. link-and-key: with the link and with the"
			+ " access key in the header " + AccessKeyPlace.HEADER_NAME + ". link-only: the access key is the last part of the"
			+ " link, so everyone who has the link can start the workflow. link-only also accepts the access key in the"
			+ " header " + AccessKeyPlace.HEADER_NAME + ", with the method POST.";

	static WebhookResponse of(WebhookView webhook) {
		return new WebhookResponse(webhook.key(), WorkflowOfATrigger.of(webhook.workflow()), webhook.name(),
				webhook.enabled(), webhook.callForm().text(),
				webhook.parameters().stream().map(WebhookParameter::of).toList(),
				WebhookController.PATH + "/" + webhook.key() + "/call",
				webhook.workflow().access().name().toLowerCase(Locale.ROOT));
	}

	/// Without the 2 names: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "WebhookResponse[key=" + key + ", access=" + access + "]";
	}

}
