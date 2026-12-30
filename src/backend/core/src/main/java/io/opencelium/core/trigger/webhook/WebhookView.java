package io.opencelium.core.trigger.webhook;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.RefusedStarts;
import io.opencelium.core.workflow.WorkflowForTrigger;

record WebhookView(String key, WorkflowForTrigger workflow, String name, boolean enabled, CallForm callForm,
		@Nullable SignatureForm signature, List<ExpectedParameter> parameters, RefusedStarts refused) {

	static WebhookView of(WebhookDocument stored, WorkflowForTrigger workflow) {
		return new WebhookView(stored.id(), workflow, stored.name(), stored.enabled(), stored.readCallForm(),
				stored.readSignature(), stored.readParameters(),
				stored.refused() == null ? RefusedStarts.NONE : stored.refused());
	}

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WebhookView[key=" + key + ", workflow=" + workflow + ", enabled=" + enabled + ", callForm=" + callForm
				+ "]";
	}

}
