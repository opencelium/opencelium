package io.opencelium.core.trigger.webhook;

import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.trigger.shared.TriggerKey;
import io.opencelium.core.trigger.shared.WriteLogText;
import io.opencelium.core.trigger.webhook.WebhookDocument.StoredParameter;
import io.opencelium.core.workflow.WorkflowForTrigger;
import io.opencelium.core.workflow.WorkflowsForTriggers;

@Service
class WebhookService {

	private static final int MAX_KEY_TRIES = 10;

	private static final Log log = LogFactory.getLog(WebhookService.class);

	private static final String NOUN = "webhook";

	private final WebhookRepository webhooks;

	private final WebhookTenantsRepository webhookTenants;

	private final WorkflowsForTriggers workflows;

	private final WriteLogText logText;

	WebhookService(WebhookRepository webhooks, WebhookTenantsRepository webhookTenants, WorkflowsForTriggers workflows,
			WriteLogText logText) {
		this.webhooks = webhooks;
		this.webhookTenants = webhookTenants;
		this.workflows = workflows;
		this.logText = logText;
	}

	/// The access comes before the other fields: an error of a field must not show that the workflow exists.
	MakeResult make(UserPrincipal sender, Map<String, @Nullable Object> body) {
		WebhookFields fields = WebhookFields.examine(body);
		if (fields.workflow() == null) {
			return new MakeResult.Invalid(fields.errors());
		}
		return workflows.find(sender, fields.workflow(), AccessLevel.EDIT)
			.map(workflow -> fields.errors().isEmpty() ? keep(sender, workflow.key(), fields)
					: new MakeResult.Invalid(fields.errors()))
			.orElseGet(MakeResult.WorkflowNotFound::new);
	}

	private MakeResult keep(UserPrincipal sender, String workflowKey, WebhookFields fields) {
		String username = logText.usernameOf(sender);
		AccessKey accessKey = AccessKey.make();
		// Before the webhook: a crash between the 2 writes must leave no webhook whose tenant a call cannot find.
		String key = keepANewKey(sender.tenantId());
		WebhookDocument webhook = new WebhookDocument(key, sender.tenantId().value(), workflowKey, fields.name(),
				fields.enabled(), fields.callForm().text(), fields.parameters().stream().map(StoredParameter::of).toList(),
				accessKey.hash());
		// Again, directly before the write: the access can change after the first examination.
		Optional<WorkflowForTrigger> workflow = workflows.find(sender, workflowKey, AccessLevel.EDIT);
		if (workflow.isEmpty()) {
			return new MakeResult.WorkflowNotFound();
		}
		webhooks.insert(webhook);
		log.info(WriteLogText.ofAUser(username, "made", NOUN, Stream.of(key), Stream.of(workflowKey)));
		return new MakeResult.Made(WebhookView.of(webhook, workflow.get()), accessKey);
	}

	private String keepANewKey(TenantId tenant) {
		for (int tries = 1; tries <= MAX_KEY_TRIES; tries++) {
			String key = TriggerKey.make();
			if (webhookTenants.keepIfNew(key, tenant)) {
				return key;
			}
		}
		throw new IllegalStateException(
				"Another webhook had the new webhook key in each of " + MAX_KEY_TRIES + " tries.");
	}

	/// Empty for an unknown key and for no access to the workflow: the 2 cases must give the same response.
	Optional<WebhookView> read(UserPrincipal reader, String key) {
		return webhooks.findByKey(key)
			.flatMap(stored -> workflows.find(reader, stored.workflowKey(), AccessLevel.VIEW)
				.map(workflow -> WebhookView.of(stored, workflow)));
	}

}
