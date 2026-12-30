package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What the database of a test holds for the global variables: the document of a global variable with its ACL entries,
 * the secrets of the tenants, and the secret that a global variable names. A test can also set a field of a document,
 * remove a document, and make the database refuse the write of a global variable.
 */
public final class StoredGlobalVariables {

	/** The collection with 1 tenant document for each secret of a tenant. */
	public static final String SECRETS_COLLECTION = "tenant_secrets";

	private final MongoTemplate mongo;

	private final TenantRunner tenantRunner;

	private final SecretProvider secrets;

	/** @param secrets the secret storage of the application, which decrypts a secret for a test */
	public StoredGlobalVariables(MongoTemplate mongo, TenantRunner tenantRunner, SecretProvider secrets) {
		this.mongo = mongo;
		this.tenantRunner = tenantRunner;
		this.secrets = secrets;
	}

	/** The document of the global variable, which must exist: the global variable key is the document ID. */
	public Document variable(String key) {
		Document stored = findVariable(key);
		assertThat(stored).as("the stored global variable %s", key).isNotNull();
		return stored;
	}

	/** @return the document of the global variable; {@code null} when no document has the key */
	public Document findVariable(String key) {
		return mongo.getCollection(GlobalVariableRequests.COLLECTION).find(new Document("_id", key)).first();
	}

	/**
	 * Sets a field in the document of the global variable, which must exist and must not have the value already, for a
	 * state that the requests of a test do not give.
	 */
	public void setField(String key, String field, Object value) {
		long changed = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$set", new Document(field, value)))
			.getModifiedCount();
		assertThat(changed).as("the changed documents of the global variable %s", key).isEqualTo(1);
	}

	/**
	 * Removes the document of the global variable, which must exist, for a state that no request gives: a stored workflow
	 * can then name a global variable that does not exist, as after a save at the same time as a delete.
	 */
	public static void remove(MongoTemplate mongo, String key) {
		long removed = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.deleteOne(new Document("_id", key))
			.getDeletedCount();
		assertThat(removed).as("the removed documents of the global variable %s", key).isEqualTo(1);
	}

	/** The global variable is then as a version of core without the value IDs wrote it. */
	public static void removeTheValueId(MongoTemplate mongo, String key) {
		long matched = mongo.getCollection(GlobalVariableRequests.COLLECTION)
			.updateOne(new Document("_id", key), new Document("$unset", new Document("valueId", "")))
			.getMatchedCount();
		assertThat(matched).as("the global variables without a value ID").isEqualTo(1);
	}

	/** Replaces the stored ACL entries of the global variable, for example by {@link #userEntry}. */
	public void setEntries(String key, Document... entries) {
		setField(key, "acl", List.of(entries));
	}

	/** The stored ACL entries of the global variable, in their stored order. */
	public List<Document> entriesOf(String key) {
		return variable(key).getList("acl", Document.class);
	}

	/** The stored form of the ACL entry with the access level for the OpenCelium user. */
	public static Document userEntry(LoggedInUser user, String level) {
		return new Document("kind", "user").append("userId", user.userId()).append("level", level);
	}

	/** The stored form of the ACL entry with the access level for each OpenCelium user of the tenant. */
	public static Document everyoneEntry(String level) {
		return new Document("kind", "everyone").append("level", level);
	}

	/** The ID of each secret of the tenants, the document ID in the collection of the tenant secrets. */
	public Set<String> secretIds() {
		Set<String> ids = new HashSet<>();
		mongo.getCollection(SECRETS_COLLECTION).distinct("_id", String.class).forEach(ids::add);
		return ids;
	}

	/** The ID of the only stored secret that the document of the global variable names. */
	public String secretIdOf(String key) {
		Document stored = variable(key);
		List<String> named = secretIds().stream().filter(id -> names(stored, id)).toList();
		assertThat(named).as("the stored secrets that the global variable names").hasSize(1);
		return named.getFirst();
	}

	/** @return {@code true} when a field of the document of a global variable has the secret ID as its text */
	public static boolean names(Document variable, String secretId) {
		return variable.toJson().contains("\"" + secretId + "\"");
	}

	/** The value of a secret of the self-host tenant, which the secret storage decrypts. */
	public String plaintextOf(String secretId) {
		byte[] value = TenantTasks.call(tenantRunner, TenantId.SELF_HOST,
				() -> secrets.read(new SecretReference(TenantId.SELF_HOST, secretId)));
		return new String(value, StandardCharsets.UTF_8);
	}

	/**
	 * Sets the rule of the collection: MongoDB then refuses each write of a global variable that does not match it. An
	 * empty rule permits each write. The rule stays for the next test, so a test removes it again.
	 */
	public void setRuleOfTheCollection(Document rule) {
		mongo.getDb().runCommand(new Document("collMod", GlobalVariableRequests.COLLECTION).append("validator", rule));
	}

}
