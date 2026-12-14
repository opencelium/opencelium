/**
 * The icons: the 1 icon endpoint for each kind of subject, the clean PNG copy of an uploaded image with its
 * fingerprint, and the {@code icons} collection. The feature knows no subject: the feature of each kind gives the
 * access rule of its subjects through the access contract of this package.
 * <p>
 * <b>API for other features:</b> the access contract with the kinds and the operations, which the feature of each kind
 * implements, and the subject icon service, which reads the fingerprints and deletes the icons of the subjects. Each
 * other type is in a sub-package, which other features cannot use.
 * <p>
 * <b>Endpoints:</b> {@code store.IconController}: the set, the read and the removal of the icon of 1 subject.
 * <p>
 * <b>Parts</b>, each with the entry class that the other parts use:
 * <ul>
 * <li>{@code store}: no entry class for other parts. It sets, reads and removes the icons, asks the access rule of
 * each kind, keeps the icons collection and implements the subject icon service.</li>
 * <li>{@code image}, {@code IconImages}: makes the clean PNG copy of an uploaded image and its fingerprint.</li>
 * </ul>
 * {@code store} uses {@code image}. {@code image} uses no other package of the feature, and this package uses no
 * sub-package.
 * <p>
 * The annotation names each other feature that this one can use; the build fails on a use of any other. The features
 * of the subjects and the authentication use this feature, so this feature uses none of them: the endpoint takes the
 * user ID of the sender from the name of the principal.
 */
@ApplicationModule(allowedDependencies = { "config", "tenant" })
package io.opencelium.core.icon;

import org.springframework.modulith.ApplicationModule;
