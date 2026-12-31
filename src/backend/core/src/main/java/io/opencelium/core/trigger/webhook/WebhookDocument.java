package io.opencelium.core.trigger.webhook;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.mapping.Document;

import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.trigger.shared.RefusedStarts;

/// `refused` is null before the first refused call. `accessKeyHash` and `signatureKeyId` are null when the webhook does not
/// have this key.
@Document(WebhookDocument.COLLECTION)
// The index is declared here, so that core makes it in the database of each tenant.
@CompoundIndex(name = "tenantId_workflowKey", def = "{ tenantId: 1, workflowKey: 1 }")
record WebhookDocument(@Id String id, String tenantId, String workflowKey, String name, boolean enabled, String callForm,
		List<StoredParameter> parameters, @Nullable String accessKeyHash, @Nullable StoredSignature signature,
		@Nullable String signatureKeyId, @Nullable RefusedStarts refused)
		implements TenantDocument {

	static final String COLLECTION = "webhooks";

	static final String ID = "_id";

	static final String WORKFLOW_KEY = "workflowKey";

	static final String NAME = "name";

	static final String ENABLED = "enabled";

	static final String CALL_FORM = "callForm";

	static final String PARAMETERS = "parameters";

	static final String ACCESS_KEY_HASH = "accessKeyHash";

	static final String SIGNATURE = "signature";

	static final String SIGNATURE_KEY_ID = "signatureKeyId";

	private static final String REFUSED = "refused";

	static final String REFUSED_COUNT = REFUSED + ".count";

	static final String LAST_REFUSED_AT = REFUSED + ".lastAt";

	static final String LAST_REFUSED_CODE = REFUSED + ".code";

	/// A stored webhook that is older than the field `parameters` gives `null` for it.
	WebhookDocument {
		parameters = parameters == null ? List.of() : List.copyOf(parameters);
	}

	CallForm readCallForm() {
		return CallForm.of(callForm)
			.orElseThrow(() -> new IllegalStateException("A stored webhook has an unknown call form."));
	}

	List<ExpectedParameter> readParameters() {
		return parameters.stream().map(StoredParameter::toParameter).toList();
	}

	@Nullable SignatureForm readSignature() {
		return signature == null ? null : signature.toSignature();
	}

	boolean lacksTheKeyOf(CallForm ofTheCalls) {
		return (ofTheCalls == CallForm.SIGNED ? signatureKeyId : accessKeyHash) == null;
	}

	WebhookDocument changedTo(ChangeFields change) {
		return new WebhookDocument(id, tenantId, workflowKey, change.name() == null ? name : change.name(),
				change.enabled() == null ? enabled : change.enabled(),
				change.callForm() == null ? callForm : change.callForm().text(),
				change.parameters() == null ? parameters : StoredParameter.listOf(change.parameters()), accessKeyHash,
				change.signature() == null ? signature : StoredSignature.of(change.signature()), signatureKeyId, refused);
	}

	/// Without the name, the hash and the secret ID: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WebhookDocument[id=" + id + ", tenantId=" + tenantId + ", workflowKey=" + workflowKey + ", enabled="
				+ enabled + ", callForm=" + callForm + "]";
	}

	record StoredParameter(String in, String path, String type, boolean required) {

		static List<StoredParameter> listOf(List<ExpectedParameter> parameters) {
			return parameters.stream().map(StoredParameter::of).toList();
		}

		private static StoredParameter of(ExpectedParameter parameter) {
			return new StoredParameter(parameter.in().text(), parameter.path(), parameter.type().text(),
					parameter.required());
		}

		ExpectedParameter toParameter() {
			ParameterPlace place = ParameterPlace.of(in)
				.orElseThrow(() -> new IllegalStateException("A stored webhook has a parameter in an unknown place."));
			ParameterType ofTheValue = ParameterType.of(type)
				.orElseThrow(() -> new IllegalStateException("A stored webhook has a parameter of an unknown type."));
			return new ExpectedParameter(place, path, ofTheValue, required);
		}

	}

	record StoredSignature(String header, @Nullable String prefix, String encoding) {

		static @Nullable StoredSignature of(@Nullable SignatureForm signature) {
			return signature == null ? null
					: new StoredSignature(signature.header(), signature.prefix(), signature.encoding().text());
		}

		SignatureForm toSignature() {
			return new SignatureForm(header, prefix, SignatureEncoding.of(encoding)
				.orElseThrow(() -> new IllegalStateException("A stored webhook has a signature in an unknown encoding.")));
		}

	}

}
