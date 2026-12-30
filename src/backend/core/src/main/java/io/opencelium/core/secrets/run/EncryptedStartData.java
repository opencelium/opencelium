package io.opencelium.core.secrets.run;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "start-data", propagate = false)
public record EncryptedStartData(int dekVersion, byte[] iv, byte[] ciphertext) {

}
