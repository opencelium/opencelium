package io.opencelium.core.user.store;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.schema.JsonSchemaObject;
import org.springframework.stereotype.Component;

import io.opencelium.core.tenant.TenantDocument;

import static org.springframework.data.mongodb.core.query.Criteria.where;

@Component
class UserIndexes implements InitializingBean {

	static final String TENANT_USERNAME = "tenantId_username_unique";

	static final String TENANT_EMAIL = "tenantId_email_unique";

	static final String TENANT_OIDC_LINK = "tenantId_oidcLink_unique";

	static final String TENANT_LDAP_LINK = "tenantId_ldapLink_directoryId_dn_unique";

	/** An older version made this index, which refuses the same DN in 2 LDAP directories. */
	static final String TENANT_LDAP_DN = "tenantId_ldapLink_unique";

	private final MongoTemplate mongo;

	UserIndexes(MongoTemplate mongo) {
		this.mongo = mongo;
	}

	@Override
	public void afterPropertiesSet() {
		mongo.indexOps(UserDocument.class).createIndex(new Index().on("tenantId", Sort.Direction.ASC)
				.on("username", Sort.Direction.ASC).unique().named(TENANT_USERNAME));
		mongo.indexOps(UserDocument.class)
				.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
						.on(UserDocument.EMAIL, Sort.Direction.ASC).unique().named(TENANT_EMAIL)
						.partial(PartialIndexFilter.of(where(UserDocument.EMAIL).type(JsonSchemaObject.Type.STRING))));
		// The filters of the 2 link indexes must say that the field exists: with a filter on its type, MongoDB does not
		// use the index for the lookup of a login.
		String issuer = UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_ISSUER;
		String subject = UserDocument.OIDC_LINKS + "." + UserDocument.OIDC_SUBJECT;
		mongo.indexOps(UserDocument.class)
				.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
						.on(issuer, Sort.Direction.ASC).on(subject, Sort.Direction.ASC).unique()
						.named(TENANT_OIDC_LINK)
						.partial(PartialIndexFilter.of(where(issuer).exists(true))));
		String directoryId = UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DIRECTORY_ID;
		String dn = UserDocument.LDAP_LINK + "." + UserDocument.LDAP_DN;
		removeIndex(TENANT_LDAP_DN);
		mongo.indexOps(UserDocument.class)
				.createIndex(new Index().on(TenantDocument.TENANT_ID, Sort.Direction.ASC)
						.on(directoryId, Sort.Direction.ASC).on(dn, Sort.Direction.ASC).unique()
						.named(TENANT_LDAP_LINK).partial(PartialIndexFilter.of(where(dn).exists(true))));
	}

	private void removeIndex(String name) {
		IndexOperations indexes = mongo.indexOps(UserDocument.class);
		if (!hasIndex(indexes, name)) {
			return;
		}
		try {
			indexes.dropIndex(name);
		}
		catch (DataAccessException ex) {
			// Another core instance can remove the index at the same time.
			if (hasIndex(indexes, name)) {
				throw ex;
			}
		}
	}

	private static boolean hasIndex(IndexOperations indexes, String name) {
		return indexes.getIndexInfo().stream().anyMatch(info -> info.getName().equals(name));
	}

}
