package aqua.blatt7.security;

import javax.crypto.Cipher;

public class CipherPair {
    private final Cipher encryptCipher;
    private final Cipher decryptCipher;

    public CipherPair(Cipher encryptCipher, Cipher decryptCipher) {
        this.encryptCipher = encryptCipher;
        this.decryptCipher = decryptCipher;
    }

    public Cipher getEncryptCipher() {
        return encryptCipher;
    }

    public Cipher getDecryptCipher() {
        return decryptCipher;
    }
}
