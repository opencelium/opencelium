package io.opencelium.core.workflow.edit;

import java.io.IOException;
import java.io.InputStream;
import java.util.Optional;
import java.util.OptionalLong;

import org.springframework.stereotype.Service;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.IfMatch;
import io.opencelium.core.workflow.shared.BodyReader;
import io.opencelium.core.workflow.shared.BodyResult;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.store.ReplaceResult;
import io.opencelium.core.workflow.store.WorkflowService;

/**
 * The change of a workflow by its owner or by the tenant admin. The first failure of these steps is the result:
 * <ol>
 * <li>The workflow key and the access of the sender. A key that no workflow has and a workflow without access for the
 * sender give the same result.</li>
 * <li>The revision number of the request against the stored one: no revision number, a header that is no strong entity
 * tag of a revision number, or another revision number.</li>
 * <li>The media type of the body, its size and its JSON form. The service reads the body only after the first 2 steps,
 * so a body that core refuses never hides that the sender has no access or an old revision number.</li>
 * <li>The replace of {@link WorkflowService}: the rules of a workflow with the comparison of its nodes with the stored
 * ones, the size of the workflow in the database, and the conditional write. An HTTP client can hold back its body, so
 * the replace examines the access and the revision number again, before the rules and in the write. The write also finds
 * a workflow name in use.</li>
 * </ol>
 * No text of a result holds a value of the body.
 */
@Service
final class WorkflowChangeService {

	private final WorkflowService workflows;

	WorkflowChangeService(WorkflowService workflows) {
		this.workflows = workflows;
	}

	/**
	 * Replaces the full workflow with the workflow of the body.
	 *
	 * @param sender        the OpenCelium user who changes the workflow
	 * @param key           the workflow key
	 * @param ifMatch       the revision number that the request gives
	 * @param contentType   the media type of the body; {@code null} for a request without it
	 * @param contentLength the length of the body in bytes; {@code null} for a body in chunks
	 * @param body          the body of the request, read only when the first 2 steps pass
	 * @return what the change did
	 * @throws IOException when the connection to the HTTP client fails during the read of the body; core keeps nothing
	 */
	ChangeResult change(UserPrincipal sender, String key, IfMatch ifMatch, String contentType, Long contentLength,
			InputStream body) throws IOException {
		OptionalLong stored = workflows.revisionForChange(sender, key);
		if (stored.isEmpty()) {
			return new ChangeResult.Refused(WorkflowError.NOT_FOUND);
		}
		long revision = stored.getAsLong();
		Optional<WorkflowError> unmet = unmetRevision(ifMatch, revision);
		if (unmet.isPresent()) {
			return new ChangeResult.Refused(unmet.get());
		}
		return switch (BodyReader.readRequest(contentType, contentLength, body)) {
			case BodyResult.Refused refused -> new ChangeResult.Refused(refused.error());
			case BodyResult.Read read -> replace(sender, key, revision, read.body());
		};
	}

	/** @return the error when the header is no revision number or not the stored one; nothing when it is */
	private static Optional<WorkflowError> unmetRevision(IfMatch ifMatch, long stored) {
		return switch (ifMatch) {
			case IfMatch.Missing _ -> Optional.of(WorkflowError.REVISION_REQUIRED);
			case IfMatch.NoRevision _ -> Optional.of(WorkflowError.REVISION_MISMATCH);
			case IfMatch.Revision given -> given.number() == stored ? Optional.empty()
					: Optional.of(WorkflowError.REVISION_MISMATCH);
		};
	}

	private ChangeResult replace(UserPrincipal sender, String key, long revision, WorkflowBody body) {
		return switch (workflows.replace(sender, key, revision, body)) {
			case ReplaceResult.Replaced replaced -> new ChangeResult.Changed(replaced.workflow());
			case ReplaceResult.Invalid invalid -> new ChangeResult.Invalid(invalid.check());
			case ReplaceResult.TooLarge _ -> new ChangeResult.Refused(WorkflowError.BODY_TOO_LARGE);
			case ReplaceResult.NameInUse _ -> new ChangeResult.Refused(WorkflowError.NAME_IN_USE);
			case ReplaceResult.NotFound _ -> new ChangeResult.Refused(WorkflowError.NOT_FOUND);
			case ReplaceResult.RevisionMismatch _ -> new ChangeResult.Refused(WorkflowError.REVISION_MISMATCH);
		};
	}

}
