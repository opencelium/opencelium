package io.opencelium.core.trigger.webhook;

import java.util.Collection;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.core.trigger.shared.MovedTriggers;
import io.opencelium.core.workflow.TriggersOfWorkflows;

@Service
class WebhooksOfWorkflows implements TriggersOfWorkflows {

	private static final Log log = LogFactory.getLog(WebhooksOfWorkflows.class);

	private final WebhookRepository webhooks;

	private final WebhookDeletion deletion;

	WebhooksOfWorkflows(WebhookRepository webhooks, WebhookDeletion deletion) {
		this.webhooks = webhooks;
		this.deletion = deletion;
	}

	@Override
	public void switchOff(Collection<String> workflowKeys) {
		MovedTriggers.switchOff(webhooks.findSwitchedOn(workflowKeys), webhooks::switchOff, WebhookService.NOUN, log);
	}

	@Override
	public void deleteOf(String workflowKey) {
		webhooks.findKeysOf(workflowKey).forEach(deletion::delete);
	}

}
