package io.opencelium.core.user.store;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Projections;

import org.springframework.modulith.NamedInterface;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoStartupPing;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.user.UserService;

@NamedInterface(name = "admin-lookup", propagate = false)
public final class AdminLookup {

	private AdminLookup() {
	}

	/**
	 * For the setup wizard, which runs before Spring. The condition must stay the same as in
	 * {@link UserService#adminExists}.
	 */
	public static boolean exists(MongoConnection connection, TenantId tenant) {
		try (MongoClient client = MongoClients.create(MongoStartupPing.checkSettings(connection))) {
			return client.getDatabase(connection.databaseName()).getCollection(UserDocument.COLLECTION)
					.find(Filters.and(Filters.eq(TenantDocument.TENANT_ID, tenant.value()),
							Filters.eq(UserDocument.ROLES, UserService.ADMIN_ROLE)))
					.projection(Projections.include("_id")).limit(1).first() != null;
		}
	}

}
