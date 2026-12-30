package io.opencelium.core.trigger.webhook;

import io.opencelium.core.workflow.WorkflowForTrigger;

record WebhookView(String key, WorkflowForTrigger workflow, String name, boolean enabled, CallForm callForm) {

	static WebhookView of(WebhookDocument stored, WorkflowForTrigger workflow) {
		return new WebhookView(stored.id(), workflow, stored.name(), stored.enabled(),
				CallForm.of(stored.callForm())
					.orElseThrow(() -> new IllegalStateException("A stored webhook has an unknown call form.")));
	}

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WebhookView[key=" + key + ", workflow=" + workflow + ", enabled=" + enabled + ", callForm=" + callForm
				+ "]";
	}

}
