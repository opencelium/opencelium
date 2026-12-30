package io.opencelium.core.trigger.webhook;

import java.util.Optional;

import org.springframework.stereotype.Service;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.CurrentTenant;

/// No method examines an access level, so only a call of a webhook may use them.
@Service
public class CalledWebhookService {

	private final WebhookRepository webhooks;

	private final WebhookTenantsRepository webhookTenants;

	private final CurrentTenant currentTenant;

	CalledWebhookService(WebhookRepository webhooks, WebhookTenantsRepository webhookTenants,
			CurrentTenant currentTenant) {
		this.webhooks = webhooks;
		this.webhookTenants = webhookTenants;
		this.currentTenant = currentTenant;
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

	/// The record of the tenant comes last: a crash between the 2 writes must leave no webhook whose tenant a call cannot
	/// find.
	public void delete(String key) {
		webhooks.delete(key);
		webhookTenants.delete(key, currentTenant.get());
	}

}
