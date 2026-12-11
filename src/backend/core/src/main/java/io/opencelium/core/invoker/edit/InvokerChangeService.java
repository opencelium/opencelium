package io.opencelium.core.invoker.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.OptionalLong;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.invoker.CheckResult;
import io.opencelium.core.invoker.InvokerError;
import io.opencelium.core.invoker.check.InvokerCheckService;
import io.opencelium.core.invoker.json.InvokerJsonForm;
import io.opencelium.core.invoker.store.InvokerService;
import io.opencelium.core.invoker.store.ReplaceResult;

/**
 * The change of the full invoker of an OpenCelium user: the body is the JSON form of the invoker, and the change keeps
 * it as the new invoker. The service examines in a fixed order, and the first failure is the result:
 * <ol>
 * <li>The invoker key and the owner. An invoker of another owner and a key that no invoker has give the same result,
 * before the service looks at the rest of the request.</li>
 * <li>The revision number of the request against the stored one: no revision number, or a header that is no revision
 * number, or another revision number.</li>
 * <li>The media type of the body, and its size against the setting {@code invokers.max-size-mb}. The service reads at
 * most 1 byte more than the limit, so a large body, also a body without a length, never fills the
 * memory, and it reads the body only after the first 2 steps, so a request without access reads none.</li>
 * <li>The body as a JSON object, and the check of the JSON form, with the same rules as an invoker file.</li>
 * <li>The conditional replace, which keeps the change only when the stored revision number is still the one of the
 * request, and the invoker name is free.</li>
 * </ol>
 * The result and the log hold no value of the body, because a value can be a credential. The fields {@code key},
 * {@code owner} and {@code icon} of the body and the sample body of each request and response are not used.
 */
@Service
final class InvokerChangeService {

	private final InvokerService invokers;

	private final InvokerCheckService checks;

	InvokerChangeService(InvokerService invokers, InvokerCheckService checks) {
		this.invokers = invokers;
		this.checks = checks;
	}

	/**
	 * @param owner   the OpenCelium user who changes the invoker
	 * @param key     the invoker key
	 * @param ifMatch the revision number that the request gives
	 * @param json    {@code true} when the media type of the body is JSON
	 * @param body    the body of the request, read only when the first steps pass
	 * @return the result of the change
	 * @throws IOException when the stream of the body cannot be read
	 */
	ChangeResult change(UserPrincipal owner, String key, IfMatch ifMatch, boolean json, InputStream body)
			throws IOException {
		OptionalLong stored = invokers.revisionOf(owner, key);
		if (stored.isEmpty()) {
			return new ChangeResult.Refused(InvokerError.INVOKER_NOT_FOUND);
		}
		Optional<InvokerError> unmet = unmetRevision(ifMatch, stored.getAsLong());
		if (unmet.isPresent()) {
			return new ChangeResult.Refused(unmet.get());
		}
		if (!json) {
			return new ChangeResult.Refused(InvokerError.CHANGE_NOT_JSON);
		}
		long limit = checks.maxFileBytes();
		byte[] bytes = body.readNBytes(Math.toIntExact(limit + 1));
		if (bytes.length > limit) {
			return new ChangeResult.Refused(InvokerError.INVOKER_TOO_LARGE);
		}
		Optional<ChangeBody> change = ChangeBody.parse(bytes);
		if (change.isEmpty()) {
			return new ChangeResult.Refused(InvokerError.INVALID_CHANGE_BODY);
		}
		CheckResult checked = checks.check(InvokerJsonForm.read(change.get().fields()));
		if (!checked.valid()) {
			return new ChangeResult.Invalid(checked.errors());
		}
		return replace(owner, key, stored.getAsLong(), checked);
	}

	private static Optional<InvokerError> unmetRevision(IfMatch ifMatch, long stored) {
		return switch (ifMatch) {
			case IfMatch.Missing _ -> Optional.of(InvokerError.REVISION_REQUIRED);
			case IfMatch.NoRevision _ -> Optional.of(InvokerError.REVISION_MISMATCH);
			case IfMatch.Revision read ->
				read.number() == stored ? Optional.empty() : Optional.of(InvokerError.REVISION_MISMATCH);
		};
	}

	private ChangeResult replace(UserPrincipal owner, String key, long revision, CheckResult checked) {
		return switch (invokers.replace(owner, key, revision, checked.invoker())) {
			case ReplaceResult.Replaced replaced -> new ChangeResult.Changed(checked.invoker(), replaced.revision());
			case ReplaceResult.UnknownKey _ -> new ChangeResult.Refused(InvokerError.INVOKER_NOT_FOUND);
			case ReplaceResult.OtherRevision _ -> new ChangeResult.Refused(InvokerError.REVISION_MISMATCH);
			case ReplaceResult.NameInUse _ -> new ChangeResult.Refused(InvokerError.INVOKER_NAME_IN_USE);
		};
	}

}
