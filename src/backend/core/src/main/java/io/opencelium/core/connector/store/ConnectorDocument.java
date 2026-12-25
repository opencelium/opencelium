package io.opencelium.core.connector.store;

import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.authz.StoredAclForm;
import io.opencelium.core.connector.shared.ConnectorProxy;
import io.opencelium.core.connector.shared.TestReason;
import io.opencelium.core.connector.shared.TestResult;
import io.opencelium.core.connector.shared.TestStatus;
import io.opencelium.core.proxy.ProxyMode;
import io.opencelium.core.tenant.TenantDocument;

/**
 * A connector of 1 tenant, a tenant document. The values are a list of entries, 1 for each value, and an item name is
 * the content of an entry and never the name of a field, because MongoDB reads {@code .} and {@code $} in a field name.
 * The components {@code owner} and {@code acl} have the names of the stored form of the access control, which its
 * query condition uses.
 *
 * @param id                  the connector key: a random value that is unique in the tenant, does not change and gives
 *                            no access
 * @param owner               the ID of the OpenCelium user who owns the connector: the one who made it, or the new
 *                            owner after a move from a deleted OpenCelium user
 * @param name                the connector name
 * @param nameKey             the connector name in lower case without a locale, the form in which the connector names
 *                            of 1 owner differ
 * @param description         the description, or {@code null}
 * @param invoker             the invoker key
 * @param timeoutSeconds      the time limit of 1 request to the external system
 * @param tlsCertificateCheck {@code false} when the connector does not check the TLS certificate of the external system
 * @param proxy               the proxy of the connector; {@code null} for a connector that was made before the
 *                            connector had a proxy, which reads as {@code inherit}
 * @param values              1 entry for each value
 * @param addresses           the accepted addresses of the connector, each as {@code scheme://host:port}, each 1 time;
 *                            empty for a connector that was made before the connector had them
 * @param test                the result of the last test with the revision number of the invoker at its start;
 *                            {@code null} for a connector without a test result, and after a change of the values,
 *                            of the proxy or of the time limit, which removes it
 * @param session             the connector session: the kept values of step items, each as a secret of the tenant, with
 *                            the revision number of the invoker when they were kept; {@code null} for a connector
 *                            without a kept value, and after a change that removes the result of the last test
 * @param acl                 the ACL entries of the connector; none while only the owner has access
 * @param revision            the revision number: 1 at the make
 * @param moveMark            {@code true} for a connector that moved from a deleted OpenCelium user to a new owner who
 *                            did not give its kept credentials: the owner must give them again for a change of a
 *                            value, as each other OpenCelium user. A change of the values that gives each kept
 *                            credential again removes the mark. {@code null} for each other connector, also for one
 *                            from before the field.
 */
@Document(ConnectorDocument.COLLECTION)
record ConnectorDocument(@Id String id, String tenantId, String owner, String name, String nameKey, String description,
		String invoker, int timeoutSeconds, boolean tlsCertificateCheck, StoredProxy proxy, List<StoredValue> values,
		List<String> addresses, StoredTest test, StoredSession session, List<org.bson.Document> acl, long revision,
		Boolean moveMark) implements TenantDocument {

	static final String COLLECTION = "connectors";

	static final String ID = "_id";

	static final String OWNER = StoredAclForm.OWNER;

	static final String ACL = StoredAclForm.ACL;

	static final String NAME = "name";

	static final String NAME_KEY = "nameKey";

	static final String DESCRIPTION = "description";

	static final String INVOKER = "invoker";

	static final String TIMEOUT_SECONDS = "timeoutSeconds";

	static final String TLS_CERTIFICATE_CHECK = "tlsCertificateCheck";

	static final String PROXY = "proxy";

	static final String VALUES = "values";

	static final String ADDRESSES = "addresses";

	static final String TEST = "test";

	static final String SESSION = "session";

	static final String REVISION = "revision";

	static final String MOVE_MARK = "moveMark";

	@PersistenceCreator
	ConnectorDocument {
		values = values == null ? List.of() : List.copyOf(values);
		addresses = addresses == null ? List.of() : List.copyOf(addresses);
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	/** A connector without the move mark. */
	ConnectorDocument(String id, String tenantId, String owner, String name, String nameKey, String description,
			String invoker, int timeoutSeconds, boolean tlsCertificateCheck, StoredProxy proxy,
			List<StoredValue> values, List<String> addresses, StoredTest test, StoredSession session,
			List<org.bson.Document> acl, long revision) {
		this(id, tenantId, owner, name, nameKey, description, invoker, timeoutSeconds, tlsCertificateCheck, proxy,
				values, addresses, test, session, acl, revision, null);
	}

	/** A connector without a connector session: the document of a make, and a stored connector without a kept value. */
	ConnectorDocument(String id, String tenantId, String owner, String name, String nameKey, String description,
			String invoker, int timeoutSeconds, boolean tlsCertificateCheck, StoredProxy proxy,
			List<StoredValue> values, List<String> addresses, StoredTest test, List<org.bson.Document> acl,
			long revision) {
		this(id, tenantId, owner, name, nameKey, description, invoker, timeoutSeconds, tlsCertificateCheck, proxy,
				values, addresses, test, null, acl, revision);
	}

	/**
	 * Whether an OpenCelium user controls the credentials of the connector, so that it gives no kept credential again
	 * for a change of a value: only the owner does, and only of a connector without the move mark.
	 *
	 * @param userId the ID of the OpenCelium user
	 */
	boolean credentialsControlledBy(String userId) {
		return userId.equals(owner) && !Boolean.TRUE.equals(moveMark);
	}

	/**
	 * @param name a connector name
	 * @return the name key of the connector name: the name in lower case without a locale
	 */
	static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/**
	 * @param stored the field {@code proxy} of a stored connector; {@code null} for a connector without one
	 * @return the connector proxy of the read form; {@link ConnectorProxy#INHERIT} for a connector without a stored
	 *         proxy
	 * @throws IllegalStateException when the stored mode is none that core knows; the text names no stored value
	 */
	static ConnectorProxy proxyOf(StoredProxy stored) {
		if (stored == null) {
			return ConnectorProxy.INHERIT;
		}
		ProxyMode mode = ProxyMode.of(stored.mode())
			.orElseThrow(() -> new IllegalStateException("The stored proxy of the connector has an unknown mode."));
		return new ConnectorProxy(mode, stored.url(), stored.username(), stored.passwordSecretId() != null);
	}

	/**
	 * Without the name, the description, the proxy, the values, the addresses and the ACL entries: a log line can show
	 * the text of a record, and the values are the credentials and the addresses of an external system.
	 */
	@Override
	public String toString() {
		return "ConnectorDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision=" + revision
				+ "]";
	}

	/**
	 * The proxy of the connector. The components have the names of the stored fields. The proxy password is not here:
	 * the secret storage keeps it, and the document holds only its ID.
	 *
	 * @param mode             the text of the mode: {@code inherit}, {@code own} or {@code none}
	 * @param url              the proxy URL of the mode {@code own}; {@code null} for the other modes
	 * @param username         the proxy username; {@code null} when the proxy has none
	 * @param passwordSecretId the ID of the secret of the proxy password; {@code null} when the proxy has none
	 */
	record StoredProxy(String mode, String url, String username, String passwordSecretId) {

		private static final String MODE = "mode";

		private static final String URL = "url";

		private static final String USERNAME = "username";

		private static final String PASSWORD_SECRET_ID = "passwordSecretId";

		/**
		 * @param fields a document with the field {@code proxy} of a connector, as a read of a few fields gives it back
		 * @return the proxy; {@code null} for a connector without the field
		 */
		static StoredProxy of(org.bson.Document fields) {
			org.bson.Document proxy = fields.get(PROXY, org.bson.Document.class);
			return proxy == null ? null : new StoredProxy(proxy.getString(MODE), proxy.getString(URL),
					proxy.getString(USERNAME), proxy.getString(PASSWORD_SECRET_ID));
		}

		/** Without the proxy URL and the proxy username: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "StoredProxy[mode=" + mode + "]";
		}

	}

	/**
	 * The result of the last test of the connector. It holds no value, no header and no body of the external system.
	 * The components have the names of the stored fields.
	 *
	 * @param status          the text of the status: {@code ok}, {@code auth-failed} or {@code down}
	 * @param testedAt        the time of the test, to the millisecond
	 * @param reason          the text of the reason; {@code null} for the status {@code ok}
	 * @param statusCode      the status code of the response; {@code null} when no response came
	 * @param step            the ID of the authentication step that failed; {@code null} when none failed
	 * @param message         the fixed message of the reason; {@code null} for the status {@code ok}
	 * @param invokerRevision the revision number of the invoker at the start of the test
	 */
	record StoredTest(String status, Instant testedAt, String reason, Integer statusCode, String step, String message,
			long invokerRevision) {

		private static final String STATUS = "status";

		private static final String TESTED_AT = "testedAt";

		private static final String REASON = "reason";

		private static final String STATUS_CODE = "statusCode";

		private static final String STEP = "step";

		private static final String MESSAGE = "message";

		private static final String INVOKER_REVISION = "invokerRevision";

		/**
		 * @param result          the result of a test
		 * @param invokerRevision the revision number of the invoker at the start of the test
		 */
		static StoredTest of(TestResult result, long invokerRevision) {
			return new StoredTest(result.status().text(), result.testedAt(),
					result.reason() == null ? null : result.reason().text(), result.statusCode(), result.step(),
					result.message(), invokerRevision);
		}

		/**
		 * @param stored the field {@code test} as a read of a few fields gives it back: a document with the stored
		 *               fields; {@code null} for a connector without a test result
		 * @return the result of the last test; {@link TestResult#NOT_TESTED} for a connector without a test result
		 * @throws IllegalStateException when the status or the reason is none that core knows, as
		 *                               {@link TestStatus#of} and {@link TestReason#of} say
		 */
		static TestResult resultOf(Object stored) {
			if (!(stored instanceof Map<?, ?> fields)) {
				return TestResult.NOT_TESTED;
			}
			Instant testedAt = ((Date) fields.get(TESTED_AT)).toInstant();
			String reason = (String) fields.get(REASON);
			Integer statusCode = fields.get(STATUS_CODE) instanceof Number code ? Integer.valueOf(code.intValue())
					: null;
			return new TestResult(TestStatus.of((String) fields.get(STATUS)), testedAt,
					reason == null ? null : TestReason.of(reason), statusCode, (String) fields.get(STEP),
					(String) fields.get(MESSAGE));
		}

		/**
		 * @param stored the field {@code test} as a read of a few fields gives it back: a document with the stored
		 *               fields; {@code null} for a connector without a test result
		 * @return the revision number of the invoker at the start of the last test; {@code null} for a connector
		 *         without a test result
		 */
		static Long invokerRevisionOf(Object stored) {
			return stored instanceof Map<?, ?> fields && fields.get(INVOKER_REVISION) instanceof Number revision
					? Long.valueOf(revision.longValue()) : null;
		}

		/** @return the result of the last test */
		TestResult toResult() {
			return new TestResult(TestStatus.of(status), testedAt, reason == null ? null : TestReason.of(reason),
					statusCode, step, message);
		}

		/**
		 * Without the message: it can name the path of an error condition, which can hold a credential in a filter.
		 */
		@Override
		public String toString() {
			return "StoredTest[status=" + status + ", testedAt=" + testedAt + ", reason=" + reason
					+ ", statusCode=" + statusCode + ", step=" + step + ", invokerRevision=" + invokerRevision + "]";
		}

	}

	/**
	 * The connector session of the connector. The components have the names of the stored fields. It holds no value:
	 * each kept value is 1 secret of the tenant, and the document holds only its ID.
	 *
	 * @param invokerRevision the revision number of the invoker when core kept the values; a connector session with
	 *                        another revision number than the invoker has counts as none
	 * @param values          1 entry for each kept value, 1 for each item name
	 */
	record StoredSession(long invokerRevision, List<StoredKept> values) {

		private static final String INVOKER_REVISION = "invokerRevision";

		private static final String VALUES = "values";

		private static final String ITEM = "item";

		private static final String SECRET_ID = "secretId";

		private static final String EXPIRES_AT = "expiresAt";

		StoredSession {
			values = values == null ? List.of() : List.copyOf(values);
		}

		/**
		 * The stored form of the connector session as a document, with the same fields, the same order and the same types
		 * each time. Each write of the field {@code session} gives the database this document, and a write that
		 * depends on the stored session compares it with this document, so that the comparison is exact.
		 */
		org.bson.Document toDocument() {
			return new org.bson.Document(INVOKER_REVISION, invokerRevision).append(VALUES,
					values.stream()
						.map(kept -> new org.bson.Document(ITEM, kept.item()).append(SECRET_ID, kept.secretId())
							.append(EXPIRES_AT, Date.from(kept.expiresAt())))
						.toList());
		}

		/** @return the secret ID of each kept value */
		List<String> secretIds() {
			return values.stream().map(StoredKept::secretId).toList();
		}

		/**
		 * The end of the lifetime of each valid kept value: the connector session counts only when its invoker revision
		 * is the one of the invoker now, and a value is valid until the end of its lifetime.
		 *
		 * @param session         the stored connector session; {@code null} for a connector without one
		 * @param invokerRevision the revision number of the invoker now; {@code null} when no invoker has the key
		 * @param now             the time now
		 * @return the end of each valid kept value, by item name; empty when no value is valid
		 */
		static Map<String, Instant> validEnds(StoredSession session, Long invokerRevision, Instant now) {
			Map<String, Instant> ends = new LinkedHashMap<>();
			if (session == null || invokerRevision == null || session.invokerRevision() != invokerRevision) {
				return ends;
			}
			for (StoredKept kept : session.values()) {
				if (kept.expiresAt().isAfter(now)) {
					ends.put(kept.item(), kept.expiresAt());
				}
			}
			return ends;
		}

		/** Only the number of values: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "StoredSession[values=" + values.size() + "]";
		}

	}

	/**
	 * The kept value of 1 step item: the secret ID of the value and the end of its lifetime.
	 *
	 * @param item      the item name
	 * @param secretId  the ID of the secret that holds the value
	 * @param expiresAt the end of the lifetime, to the millisecond
	 */
	record StoredKept(String item, String secretId, Instant expiresAt) {

		/** Without the secret ID: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "StoredKept[item=" + item + ", expiresAt=" + expiresAt + "]";
		}

	}

	/**
	 * The value of 1 item: the text of a public item, or the secret ID of a protected item.
	 *
	 * @param item     the item name
	 * @param text     the value of a public item; {@code null} for a protected item
	 * @param secretId the ID of the secret of a protected item; {@code null} for a public item
	 */
	record StoredValue(String item, String text, String secretId) {

		private static final String ITEM = "item";

		private static final String TEXT = "text";

		private static final String SECRET_ID = "secretId";

		/**
		 * @param fields a document with the field {@code values} of a connector, as a read of a few fields gives it back
		 * @return the entry of each value, in their stored order; empty for a connector without a value
		 */
		static List<StoredValue> listOf(org.bson.Document fields) {
			return fields.getList(ConnectorDocument.VALUES, org.bson.Document.class, List.of())
				.stream()
				.map(value -> new StoredValue(value.getString(ITEM), value.getString(TEXT), value.getString(SECRET_ID)))
				.toList();
		}

		/** Without the text: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "StoredValue[item=" + item + "]";
		}

	}

}
