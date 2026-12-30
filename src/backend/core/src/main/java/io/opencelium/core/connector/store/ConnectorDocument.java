package io.opencelium.core.connector.store;

import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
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
import io.opencelium.execution.reference.ConnectorValuePart;

/**
 * The component names, also those of the records inside, are the names of the stored fields, and the access conditions
 * use {@code owner} and {@code acl}: after a rename, core does not find the field in a stored connector.
 */
@Document(ConnectorDocument.COLLECTION)
record ConnectorDocument(@Id String id, String tenantId, String owner, String name, String nameKey, String description,
		String invoker, int timeoutSeconds, boolean tlsCertificateCheck, StoredProxy proxy, List<StoredValue> values,
		List<String> globalVariables, List<String> addresses, StoredTest test, StoredSession session,
		List<org.bson.Document> acl, long revision, Boolean moveMark) implements TenantDocument {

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

	static final String GLOBAL_VARIABLES = "globalVariables";

	static final String ADDRESSES = "addresses";

	static final String TEST = "test";

	static final String SESSION = "session";

	static final String REVISION = "revision";

	static final String MOVE_MARK = "moveMark";

	/** A stored connector that is older than a field gives {@code null} for it. */
	@PersistenceCreator
	ConnectorDocument {
		values = values == null ? List.of() : List.copyOf(values);
		globalVariables = globalVariables == null ? List.of() : List.copyOf(globalVariables);
		addresses = addresses == null ? List.of() : List.copyOf(addresses);
		acl = acl == null ? List.of() : List.copyOf(acl);
	}

	ConnectorDocument(String id, String tenantId, String owner, String name, String nameKey, String description,
			String invoker, int timeoutSeconds, boolean tlsCertificateCheck, StoredProxy proxy,
			List<StoredValue> values, List<String> addresses, StoredTest test, StoredSession session,
			List<org.bson.Document> acl, long revision) {
		this(id, tenantId, owner, name, nameKey, description, invoker, timeoutSeconds, tlsCertificateCheck, proxy,
				values, globalVariablesOf(values), addresses, test, session, acl, revision, null);
	}

	ConnectorDocument(String id, String tenantId, String owner, String name, String nameKey, String description,
			String invoker, int timeoutSeconds, boolean tlsCertificateCheck, StoredProxy proxy,
			List<StoredValue> values, List<String> addresses, StoredTest test, List<org.bson.Document> acl,
			long revision) {
		this(id, tenantId, owner, name, nameKey, description, invoker, timeoutSeconds, tlsCertificateCheck, proxy,
				values, addresses, test, null, acl, revision);
	}

	/**
	 * The move mark is on a connector that the owner got at the delete of another OpenCelium user: the owner did not
	 * give its credentials.
	 */
	boolean credentialsControlledBy(String userId) {
		return userId.equals(owner) && !Boolean.TRUE.equals(moveMark);
	}

	static String nameKeyOf(String name) {
		return name.toLowerCase(Locale.ROOT);
	}

	/** Each write of the values must write these names too: a search for a global variable reads only them. */
	static List<String> globalVariablesOf(List<StoredValue> values) {
		Set<String> names = new LinkedHashSet<>();
		for (StoredValue value : values) {
			if (value.text() == null) {
				continue;
			}
			for (ConnectorValuePart part : ConnectorValuePart.readText(value.text())) {
				if (part instanceof ConnectorValuePart.GlobalVariable(String name)) {
					names.add(name);
				}
			}
		}
		return List.copyOf(names);
	}

	static ConnectorProxy proxyOf(StoredProxy stored) {
		if (stored == null) {
			return ConnectorProxy.INHERIT;
		}
		ProxyMode mode = ProxyMode.of(stored.mode())
			.orElseThrow(() -> new IllegalStateException("The stored proxy of the connector has an unknown mode."));
		return new ConnectorProxy(mode, stored.url(), stored.username(), stored.passwordSecretId() != null);
	}

	@Override
	public String toString() {
		// Without the name, the description, the proxy, the values and the addresses: a log line can show this text.
		return "ConnectorDocument[id=" + id + ", tenantId=" + tenantId + ", owner=" + owner + ", revision=" + revision
				+ "]";
	}

	record StoredProxy(String mode, String url, String username, String passwordSecretId) {

		private static final String MODE = "mode";

		private static final String URL = "url";

		private static final String USERNAME = "username";

		private static final String PASSWORD_SECRET_ID = "passwordSecretId";

		static StoredProxy of(org.bson.Document fields) {
			org.bson.Document proxy = fields.get(PROXY, org.bson.Document.class);
			return proxy == null ? null : new StoredProxy(proxy.getString(MODE), proxy.getString(URL),
					proxy.getString(USERNAME), proxy.getString(PASSWORD_SECRET_ID));
		}

		@Override
		public String toString() {
			// Without the proxy URL and the proxy username: a log line can show this text.
			return "StoredProxy[mode=" + mode + "]";
		}

	}

	record StoredTest(String status, Instant testedAt, String reason, Integer statusCode, String step, String message,
			long invokerRevision) {

		private static final String STATUS = "status";

		private static final String TESTED_AT = "testedAt";

		private static final String REASON = "reason";

		private static final String STATUS_CODE = "statusCode";

		private static final String STEP = "step";

		private static final String MESSAGE = "message";

		private static final String INVOKER_REVISION = "invokerRevision";

		static StoredTest of(TestResult result, long invokerRevision) {
			return new StoredTest(result.status().text(), result.testedAt(),
					result.reason() == null ? null : result.reason().text(), result.statusCode(), result.step(),
					result.message(), invokerRevision);
		}

		static StoredTest of(TestResult result, long invokerRevision, Map<String, String> valueIds) {
			throw new UnsupportedOperationException();
		}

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

		static Long invokerRevisionOf(Object stored) {
			return stored instanceof Map<?, ?> fields && fields.get(INVOKER_REVISION) instanceof Number revision
					? Long.valueOf(revision.longValue()) : null;
		}

		TestResult toResult() {
			return new TestResult(TestStatus.of(status), testedAt, reason == null ? null : TestReason.of(reason),
					statusCode, step, message);
		}

		TestResult resultFor(@Nullable Long currentInvokerRevision, Map<String, String> currentValueIds) {
			throw new UnsupportedOperationException();
		}

		@Override
		public String toString() {
			// Without the message: it can name a path, and the filter of a path can hold a credential.
			return "StoredTest[status=" + status + ", testedAt=" + testedAt + ", reason=" + reason
					+ ", statusCode=" + statusCode + ", step=" + step + ", invokerRevision=" + invokerRevision + "]";
		}

	}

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
		 * Always the same fields in the same order: a conditional write compares this document with the stored one, and
		 * MongoDB also compares the order.
		 */
		org.bson.Document toDocument() {
			return new org.bson.Document(INVOKER_REVISION, invokerRevision).append(VALUES,
					values.stream()
						.map(kept -> new org.bson.Document(ITEM, kept.item()).append(SECRET_ID, kept.secretId())
							.append(EXPIRES_AT, Date.from(kept.expiresAt())))
						.toList());
		}

		List<String> secretIds() {
			return values.stream().map(StoredKept::secretId).toList();
		}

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

		@Override
		public String toString() {
			return "StoredSession[values=" + values.size() + "]";
		}

	}

	record StoredKept(String item, String secretId, Instant expiresAt) {

		@Override
		public String toString() {
			// Without the secret ID: a log line can show this text.
			return "StoredKept[item=" + item + ", expiresAt=" + expiresAt + "]";
		}

	}

	/**
	 * An item name is the content of an entry and never the name of a field, because MongoDB reads {@code .} and
	 * {@code $} in a field name.
	 */
	record StoredValue(String item, String text, String secretId) {

		private static final String ITEM = "item";

		private static final String TEXT = "text";

		private static final String SECRET_ID = "secretId";

		static List<StoredValue> listOf(org.bson.Document fields) {
			return fields.getList(ConnectorDocument.VALUES, org.bson.Document.class, List.of())
				.stream()
				.map(value -> new StoredValue(value.getString(ITEM), value.getString(TEXT), value.getString(SECRET_ID)))
				.toList();
		}

		@Override
		public String toString() {
			// Without the text and the secret ID: a log line can show this text.
			return "StoredValue[item=" + item + "]";
		}

	}

}
