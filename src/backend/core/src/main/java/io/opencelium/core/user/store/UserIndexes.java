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

/**
 * Creates the indexes of the users collection at startup; Spring Data's automatic index creation is off. A username
 * and an email are each unique in a tenant. The email is optional: only a user with an email is in its index, so that
 * many users of a tenant can have none. A pair of issuer and subject, an OIDC link, is unique in a tenant too: it is
 * the key of the user of an IdP account, so the database refuses a second user for it, also when 2 logins of the same
 * account make a user at the same time. Only a user with an OIDC link is in that index. Its filter says that the
 * issuer exists, so that the query of {@link UserRepository#findByOidcLink} can use the index. The directory ID and
 * the DN of an LDAP link are unique together in a tenant for the same reason: they are the key of the user of an LDAP
 * account, and 2 LDAP directories can hold the same DN. Only a user with an LDAP link is in that index, and its filter
 * says that the DN exists, for the query of {@link UserRepository#findByLdapLink}. A database can still have the
 * unique index on the DN alone, which refuses the same DN in 2 LDAP directories, so startup removes it.
 */
@Component
class UserIndexes implements InitializingBean {

	static final String TENANT_USERNAME = "tenantId_username_unique";

	static final String TENANT_EMAIL = "tenantId_email_unique";

	static final String TENANT_OIDC_LINK = "tenantId_oidcLink_unique";

	/** The unique index of the LDAP links: the directory ID and the DN together. */
	static final String TENANT_LDAP_LINK = "tenantId_ldapLink_directoryId_dn_unique";

	/**
	 * The name of an index that a database can still have from the time when an LDAP link held only the DN. It refuses
	 * the same DN in 2 LDAP directories, so startup removes it.
	 */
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

	/**
	 * Removes the index when the users collection has it. 2 core instances can start at the same time, so a failed
	 * removal is an error only when the index is still there.
	 */
	private void removeIndex(String name) {
		IndexOperations indexes = mongo.indexOps(UserDocument.class);
		if (!hasIndex(indexes, name)) {
			return;
		}
		try {
			indexes.dropIndex(name);
		}
		catch (DataAccessException ex) {
			if (hasIndex(indexes, name)) {
				throw ex;
			}
		}
	}

	private static boolean hasIndex(IndexOperations indexes, String name) {
		return indexes.getIndexInfo().stream().anyMatch(info -> info.getName().equals(name));
	}

}
