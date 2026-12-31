package io.opencelium.core.trigger.webhook;

import java.util.List;
import java.util.Locale;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.LastRun;
import io.opencelium.core.trigger.shared.RefusedStarts;
import io.opencelium.core.trigger.shared.WorkflowOfATrigger;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "Webhook", description = "The read form of a webhook. It never has the access key or the signature key."
		+ " Each field is in the body, also a field with null.")
record WebhookResponse(@Schema(description = "The webhook key.") String key,
		@Schema(description = "The workflow of the webhook.") WorkflowOfATrigger workflow,
		@Schema(description = "The webhook name.") String name,
		@Schema(description = "true when the webhook is on.") boolean enabled,
		@Schema(description = WebhookResponse.CALL_FORM_TEXT,
				allowableValues = { "link-and-key", "link-only", "signed" })
		String callForm,
		@Schema(description = "How the other system sends the signature of a call, or null when the webhook has no"
				+ " signature.")
		@Nullable WebhookSignature signature,
		@Schema(description = "The expected parameters. An empty list when core examines no value of a call.")
		List<WebhookParameter> parameters,
		@Schema(description = "The path of a call of the webhook, without the access key.") String callPath,
		@Schema(description = "The newest run of the webhook, or null when the webhook has no run. Core leaves out a run"
				+ " whose stored run record is damaged.")
		@Nullable LastRun lastRun,
		@Schema(description = "The calls with the correct access key or a correct signature that started no run. Core keeps"
				+ " no run record for such a call. A call with an incorrect access key or an incorrect signature, a signed"
				+ " call with a body above the limit, and a call that gets the status code 405, 415 or 500, does not count. A"
				+ " change of the webhook, a new access key and a new signature key keep the count.")
		Refused refused,
		@Schema(description = "The access level of the OpenCelium user on the workflow: view, execute, edit, delete or"
				+ " admin.") String access) {

	static final String CALL_FORM_TEXT = "How another system calls the webhook. link-and-key: with the link and with the"
			+ " access key in the header " + AccessKeyPlace.HEADER_NAME + ". link-only: the access key is the last part of the"
			+ " link, so everyone who has the link can start the workflow. link-only also accepts the access key in the"
			+ " header " + AccessKeyPlace.HEADER_NAME + ", with the method POST. signed: the other system signs the body of"
			+ " each call with the signature key, and sends the signature in a header. No call has the signature key, and an"
			+ " access key is not permitted.";

	static WebhookResponse of(WebhookWithLastRun found) {
		WebhookView webhook = found.webhook();
		return new WebhookResponse(webhook.key(), WorkflowOfATrigger.of(webhook.workflow()), webhook.name(),
				webhook.enabled(), webhook.callForm().text(), WebhookSignature.of(webhook.signature()),
				webhook.parameters().stream().map(WebhookParameter::of).toList(),
				WebhookController.PATH + "/" + webhook.key() + "/call", LastRun.of(found.lastRun()),
				Refused.of(webhook.refused()),
				webhook.workflow().access().name().toLowerCase(Locale.ROOT));
	}

	/// Without the 2 names: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "WebhookResponse[key=" + key + ", access=" + access + "]";
	}

	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "WebhookRefusedCalls", description = "The refused calls of a webhook.")
	record Refused(@Schema(description = "The number of the refused calls.") long count,
			@Schema(description = "The time of the last refused call in ISO 8601 and in UTC, for example"
					+ " 2030-01-01T10:05:00Z, or null when the count is 0.")
			@Nullable String lastAt,
			@Schema(description = "The reason of the last refused call: webhook-off (the webhook was off), wrong-call-form"
					+ " (the call form does not permit an access key, an access key in the link, or a signed call),"
					+ " body-too-large, parameters-incorrect, run-skipped (another run of the workflow waited or was open, and"
					+ " the workflow has the choice skip for its second start) or too-many-waiting (the run queue was full);"
					+ " null when the count is 0. For webhook-off and wrong-call-form, the caller got the status code 404. If"
					+ " both apply, the reason is webhook-off.")
			@Nullable String code) {

		private static Refused of(RefusedStarts refused) {
			return new Refused(refused.count(), refused.lastAt() == null ? null : refused.lastAt().toString(),
					refused.code());
		}

	}

}
