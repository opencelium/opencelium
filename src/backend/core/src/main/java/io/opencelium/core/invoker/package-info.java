/**
 * The invokers: the check of an invoker file, the upload of invoker files, the list of the invokers of an owner, the
 * read of an invoker, the download of invokers as 1 XML file or 1 ZIP file of XML files, and the delete of invokers.
 * <p>
 * This package holds what 2 or more parts of the feature use: the setting and the limits, the check result with its
 * error codes and its conversion warnings, the element tree of a file and the model that comes from it, the kind of a
 * body, the text of a default value, and the error responses. Each part is in a sub-package, and this package uses none
 * of them. Another part uses only the entry class of a part:
 * <ul>
 * <li>{@code check}, entry {@code InvokerCheckService}: reads 1 invoker file, converts an old invoker file, examines
 * its structure, and builds its model.</li>
 * <li>{@code legacy}, entry {@code LegacyInvokerConverter}: makes the element tree of an invoker of the current format
 * from the element tree of an old invoker file, and gives the conversion warnings. A second pass removes the
 * paginations of the converted invoker that break a rule, and chooses its test operation, with the rules.</li>
 * <li>{@code rules}, entry {@code InvokerRules}: examines the model against the rules of the format, and tells whether
 * an operation can be the test operation and whether its pagination breaks a rule.</li>
 * <li>{@code upload}, entry {@code UploadReader}: reads the invoker files of an upload, XML files or 1 ZIP file.</li>
 * <li>{@code store}, entry {@code InvokerService}: keeps, replaces, lists and reads the invokers of an owner, finds
 * the invokers of a download, and deletes 1 invoker or a list of invokers of the owner. The list gives each invoker
 * with the username of its owner, which the service reads from the users feature. The read gives the model of the
 * invoker with its revision number. Its endpoints use the read for the JSON form and for the header {@code ETag}, and
 * the download writes the XML file of each invoker with the entry of {@code xml}.</li>
 * <li>{@code json}, entry {@code InvokerJsonForm}: writes the JSON form of an invoker.</li>
 * <li>{@code xml}, entry {@code InvokerXmlWriter}: writes the XML file of an invoker model.</li>
 * <li>{@code edit}, no entry for another part: the endpoints that delete 1 invoker or a list of invokers, and the reader
 * of the body of the delete of a list. They use the entry of {@code store}.</li>
 * </ul>
 * The annotation names each other feature that this one can use; the build fails on a use of any other.
 */
@ApplicationModule(allowedDependencies = { "auth", "config", "settings", "tenant", "user::username-lookup" })
package io.opencelium.core.invoker;

import org.springframework.modulith.ApplicationModule;
