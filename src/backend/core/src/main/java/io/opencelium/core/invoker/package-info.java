/**
 * The invokers: the check of an invoker file, the upload of invoker files, the list of the invokers of an OpenCelium
 * user, the read of an invoker, the download of invokers as 1 XML file or 1 ZIP file of XML files, the change of the
 * full invoker, of 1 operation or of some parts, the delete of invokers, and the read of the owner and the ACL entries
 * of an invoker and the set, the change and the removal of the ACL entry of 1 OpenCelium user or of the ACL entry for
 * each OpenCelium user of the tenant.
 * <p>
 * This package holds what 2 or more parts of the feature use: the setting and the limits, the check result with its
 * error codes and its conversion warnings, the element tree of a file and the model that comes from it, the kind of a
 * body, the text of a default value, the character rule of XML 1.0, and the error responses. Each part is in a
 * sub-package, and this package uses none of them. Another part uses only the entry class of a part:
 * <ul>
 * <li>{@code check}, entry {@code InvokerCheckService}: reads 1 invoker file, converts an old invoker file, examines
 * its structure, and builds its model. It also examines the element tree of a JSON form, which has no file, with the
 * same structure check, rules and size limit, and with the depth limit that the XML reader has.</li>
 * <li>{@code legacy}, entry {@code LegacyInvokerConverter}: makes the element tree of an invoker of the current format
 * from the element tree of an old invoker file, and gives the conversion warnings. A second pass removes the
 * paginations of the converted invoker that break a rule, and chooses its test operation, with the rules.</li>
 * <li>{@code rules}, entry {@code InvokerRules}: examines the model against the rules of the format, and tells whether
 * an operation can be the test operation and whether its pagination breaks a rule.</li>
 * <li>{@code upload}, entry {@code UploadReader}: reads the invoker files of an upload, XML files or 1 ZIP file.</li>
 * <li>{@code store}, entry {@code InvokerService}: keeps, replaces, lists and reads the invokers, finds the invokers
 * of a download, and deletes 1 invoker or a list of invokers. The list gives the invokers that the
 * OpenCelium user owns and the invokers with an ACL entry for that user or for each OpenCelium user, each with the
 * username of its owner, which the service reads from the users feature, with the access level of the OpenCelium
 * user, and with the fingerprint of its icon, which the service reads from the icons feature with 1 read for the
 * whole list. The read and the download give an invoker to each OpenCelium user with an access level on it. The read
 * gives the model of the invoker with its revision number and the fingerprint of its icon. Its endpoints use the read
 * for the JSON form with the field {@code icon} and for the header {@code ETag}, and the download writes the XML file
 * of each invoker with the entry of {@code xml}; the file holds no icon. The delete of an invoker also deletes its
 * icon, after the invoker. It tells whether an OpenCelium user has the access level {@code view} or {@code edit} on
 * an invoker, for the access rule of the icons. The replace of the parts of an invoker is 1 conditional update on the
 * access condition and the revision number, and its result tells what it did; it keeps the owner and the ACL entries
 * and the icon. A change needs the access level {@code edit}, and a delete needs
 * the access level {@code delete}: the service asks the access control, which refuses an access level that is too low.
 * The delete of a list examines the access of each key first and names the keys that it refuses. It also reads
 * the owner and the ACL entries of 1 invoker of any owner in the tenant, and asks the access control whether the
 * OpenCelium user has the access level that the operation needs. It sets and removes the ACL entry of 1 OpenCelium
 * user and the ACL entry for each OpenCelium user of the tenant: it builds the new list of entries from the stored
 * list that it read, and replaces the list in 1 conditional update that matches only while the stored list is
 * unchanged. A write that loses a race reads the list and examines the access again. Thus an invoker has 1 entry or
 * less for each OpenCelium user and 1 entry or less for all OpenCelium users of the tenant, and those writes keep the
 * revision number.</li>
 * <li>{@code json}, entry {@code InvokerJsonForm}: writes the JSON form of an invoker, reads a JSON form into the
 * element tree of the invoker format, and gives the JSONPath of an element path.</li>
 * <li>{@code xml}, entry {@code InvokerXmlWriter}: writes the XML file of an invoker model.</li>
 * <li>{@code edit}, no entry for another part: the endpoints that change the full invoker, 1 operation or some parts,
 * and delete 1 invoker or a list of invokers, for each OpenCelium user with the access level that the operation needs.
 * The service that examines a change in its order holds the refusal of the access control as one of its results. The
 * part also holds the merge of the body of a change of 1 operation or of some parts into the JSON form of the stored
 * invoker, the reader of the header {@code If-Match}, and the readers of the body of a change and of the body of the
 * delete of a list. They use the entries of {@code check}, {@code json} and {@code store}.</li>
 * <li>{@code access}, no entry for another part: the endpoints that give the owner and the ACL entries of an invoker
 * to an OpenCelium user with the access level {@code admin}, and that set, change or remove the ACL entry of 1
 * OpenCelium user or the ACL entry for each OpenCelium user of the tenant. The read service gives the owner and the
 * entries with usernames. The share service examines the access first, then the body, then the OpenCelium user of the
 * entry, which the users feature finds by its username or its email, and it refuses an entry for the owner. An entry
 * for each OpenCelium user has no such user. It writes 1 log line for each change of an entry. They use the entry of
 * {@code store}.</li>
 * <li>{@code icon}, no entry for another part: the access rule of the icons of the invokers, which the icons feature
 * asks: an OpenCelium user with the access level {@code view} reads the icon of an invoker, and an OpenCelium user
 * with the access level {@code edit} sets and removes it. It uses the entry of {@code store}.</li>
 * </ul>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "authz", "config", "icon", "settings", "tenant",
		"user::username-lookup" })
package io.opencelium.core.invoker;

import org.springframework.modulith.ApplicationModule;
