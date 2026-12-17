package aqua.blatt7.security;

import javax.crypto.Cipher;

public class CipherPair {
    private Cipher encryptCipher;
    private Cipher decryptCipher;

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
