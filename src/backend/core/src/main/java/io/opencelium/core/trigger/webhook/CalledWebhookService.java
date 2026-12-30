package io.opencelium.core.trigger.webhook;

import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;

/// No method examines an access level, so only a call of a webhook may use them.
@Service
public class CalledWebhookService {

	private final WebhookRepository webhooks;

	private final WebhookTenantsRepository webhookTenants;

	private final WebhookDeletion deletion;

	CalledWebhookService(WebhookRepository webhooks, WebhookTenantsRepository webhookTenants,
			WebhookDeletion deletion) {
		this.webhooks = webhooks;
		this.webhookTenants = webhookTenants;
		this.deletion = deletion;
	}

	public Optional<TenantId> findTenantOf(String key) {
		return webhookTenants.findTenantOf(key);
	}

	/// Empty for each reason of a refusal: the answer to the caller must not show which one it is.
	public Optional<CalledWebhook> findForCall(String key, String accessKey, AccessKeyPlace place) {
		return webhooks.findByKey(key)
			.filter(stored -> new AccessKey(accessKey).hasHash(stored.accessKeyHash()))
			.filter(WebhookDocument::enabled)
			.filter(stored -> stored.readCallForm().permits(place))
			.map(stored -> new CalledWebhook(stored.id(), stored.workflowKey(), stored.name(), stored.readParameters()));
	}

	public void delete(String key) {
		deletion.delete(key);
	}

}
