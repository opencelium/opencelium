/**
 * The invokers: the check, the upload, the make, the list, the read, the download, the change and the delete of
 * invokers, and the owner and the ACL entries of an invoker.
 * <p>
 * <b>API for other features:</b> the items of the config of an invoker for the connectors: {@code items.InvokerItems},
 * {@code items.InvokerItem}, {@code items.InvokerParts}, {@code items.InvokerRunParts}, {@code items.InvokerTestParts}
 * and {@code items.ItemAccess}.
 * <p>
 * The name {@code connectors} opens these 6 types to the connector feature only. A feature whose resources name an
 * invoker key implements the contract {@code use.InvokerUse}, so that the delete of an invoker can refuse an invoker
 * in use. The name {@code in-use} opens it to the connector feature only. This package has no type. Each other type
 * is in a sub-package, which other features cannot use.
 * <p>
 * <b>Endpoints</b>, 1 controller for each part that has endpoints:
 * <ul>
 * <li>{@code store.InvokerController}: the upload, the make from a JSON form, the list, the read and the download of
 * invokers.</li>
 * <li>{@code edit.InvokerEditController}: the change of the full invoker, of 1 operation or of some parts, and the
 * delete of 1 invoker or of a list of invokers.</li>
 * <li>{@code access.InvokerAccessController}: the read of the owner and the ACL entries of an invoker, and the set,
 * the change and the removal of an ACL entry.</li>
 * <li>{@code check.InvokerCheckController}: the check of 1 invoker file, which keeps nothing.</li>
 * </ul>
 * <b>Parts</b>, each with the entry class that the other parts use:
 * <ul>
 * <li>{@code check}, {@code InvokerCheckService}: reads, converts and examines 1 invoker file or the element tree of a
 * JSON form, and builds its model.</li>
 * <li>{@code legacy}, {@code LegacyInvokerConverter}: converts the element tree of an old invoker file to the current
 * format, and gives the conversion warnings.</li>
 * <li>{@code rules}, {@code InvokerRules}: examines the model against the rules of the format.</li>
 * <li>{@code upload}, {@code UploadReader}: reads the invoker files of an upload, XML files or 1 ZIP file.</li>
 * <li>{@code store}, {@code InvokerService}: keeps, makes, lists, reads, replaces and deletes the invokers, and asks
 * the access control for the access level that each operation needs. It also implements the contract of the share
 * feature on the stored owner and ACL entries of the invokers. {@code InvokerMove} of the same part implements the
 * contract of the user feature for the move of the invokers of a deleted OpenCelium user to a new owner, and for the
 * removal of the ACL entries for that OpenCelium user. The part declares the upload to the feature {@code auth}, which
 * refuses each other multipart request.</li>
 * <li>{@code items}, {@code InvokerItems}: gives the items of the config of 1 invoker, with the access, the required
 * flag and the default value of each item, to an OpenCelium user with the access level {@code view}. A second
 * operation gives the same items with the URL of each request of the invoker, from 1 read of the invoker. A third
 * operation gives the read of a connector the access and the required flag of each item, without a default value and
 * without an access level on the invoker. A fourth operation gives a connector test the test operation, the
 * authentication steps, the items with the encode and the text of each private item, and the revision number of the
 * invoker, without an access level on the invoker. A fifth operation gives the revision numbers of a list of
 * invokers, without an access level on the invoker, for the read and the list of connectors. A sixth operation gives the
 * access and the required flag of each item of a list of invokers, without a default value and without an access level on
 * the invoker, for the placeholders in the expressions of a workflow. It gives them to an action for 1 invoker at a
 * time, because the items of all invokers together can be too large for the memory. A seventh operation gives a run the
 * items, the authentication steps and the operations that a workflow names, without an access level on the invoker. The
 * part uses {@code InvokerService} and, without an access level, reads no other part of the invoker than
 * these.</li>
 * <li>{@code use}, {@code InvokerUse}: the contract that gives the invoker keys in use by the resources of another
 * feature. The other feature implements it, and {@code store} calls each implementation.</li>
 * <li>{@code json}, {@code InvokerJsonForm}: writes and reads the JSON form of an invoker.</li>
 * <li>{@code xml}, {@code InvokerXmlWriter}: writes the XML file of an invoker.</li>
 * <li>{@code edit}: no entry class for other parts.</li>
 * <li>{@code access}: no entry class for other parts. Its endpoints call the share service with
 * {@code InvokerService}.</li>
 * <li>{@code icon}: no entry class for other parts. It gives the icons feature the access rule of the invoker
 * icons.</li>
 * </ul>
 * <b>Shared by the parts:</b> {@code model} holds the element tree and the model of a file, the check result with its
 * error codes and its conversion warnings, the body of a request that is 1 JSON object, and the setting and the
 * limits. {@code shared} holds the error responses, the line of the requests of each OpenCelium user, the refusal of
 * an upload and the body forms of the API documentation. {@code shared} uses {@code model}. Neither of them uses a part,
 * and this package uses no sub-package.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "icon", "settings", "share", "share::move",
		"tenant", "user::owned-resources", "user::username-lookup" })
package io.opencelium.core.invoker;

import org.springframework.modulith.ApplicationModule;
