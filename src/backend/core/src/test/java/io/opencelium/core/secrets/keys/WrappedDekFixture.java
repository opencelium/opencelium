package io.opencelium.core.secrets.keys;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Optional;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.DeploymentMode;

/// In this package, because only this package can read a master key.
public final class WrappedDekFixture {

	private WrappedDekFixture() {
	}

	public static WrappedDek wrappedWith(Path keyFile, Instant createdAt) {
		byte[] dek = new byte[DekWrapper.DEK_LENGTH];
		new SecureRandom().nextBytes(dek);
		var resolver = new RootKeyResolver(DeploymentMode.SELF_HOST, name -> null, Optional.of(keyFile),
				keyFile.getParent(), new RootKeyGenerator());
		try (RootKey rootKey = resolver.load().orElseThrow()) {
			return new DekWrapper().wrap(rootKey, TenantId.SELF_HOST, 1, dek, createdAt);
		}
	}

}
