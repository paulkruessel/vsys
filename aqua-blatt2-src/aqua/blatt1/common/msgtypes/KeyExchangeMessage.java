package aqua.blatt1.common.msgtypes;

import java.io.Serializable;
import java.security.PublicKey;

public class KeyExchangeMessage implements Serializable {
    private final PublicKey publicKey;
    private final byte[] encryptedKey;

    public KeyExchangeMessage(PublicKey publicKey) {
        this.publicKey = publicKey;
        this.encryptedKey = null;
    }

    public KeyExchangeMessage(byte[] encryptedKey) {
        this.publicKey = null;
        this.encryptedKey = encryptedKey;
    }
    public PublicKey getPublicKey() {
        return publicKey;
    }

    public byte[] getEncryptedKey() {
        return encryptedKey;
    }
}
