package aqua.blatt7.security;

import java.io.IOException;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;

import javax.crypto.BadPaddingException;
import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.NoSuchPaddingException;
import javax.crypto.SealedObject;
import javax.crypto.spec.SecretKeySpec;

import messaging.Endpoint;
import messaging.Message;

public class SecureEndpoint extends Endpoint {

    private final SecretKeySpec SECRET_KEY = new SecretKeySpec("CAFEBABECAFEBABE".getBytes(StandardCharsets.UTF_8), "AES");
    private final Endpoint ENDPOINT;
    private Cipher encryptCipher;
    private Cipher decryptCipher;

    public SecureEndpoint(int port) {
        super();
        ENDPOINT = new Endpoint(port);
        try {
            initializeCiphers();
        } catch (NoSuchAlgorithmException | NoSuchPaddingException | InvalidKeyException e) {
            throw new RuntimeException(e);
        }
    }

    public SecureEndpoint() {
        super();
        ENDPOINT = new Endpoint();
        try {
            initializeCiphers();
        } catch (NoSuchAlgorithmException | NoSuchPaddingException | InvalidKeyException e) {
            throw new RuntimeException(e);
        }
    }

    private void initializeCiphers() throws NoSuchAlgorithmException, NoSuchPaddingException, InvalidKeyException {
        encryptCipher = Cipher.getInstance("AES");
        encryptCipher.init(Cipher.ENCRYPT_MODE, SECRET_KEY);

        decryptCipher = Cipher.getInstance("AES");
        decryptCipher.init(Cipher.DECRYPT_MODE, SECRET_KEY);
    }

    @Override
    public void send(InetSocketAddress target, Serializable payload) {
        SealedObject sealedObject;
        try {
            synchronized(encryptCipher) {
                sealedObject = new SealedObject(payload, encryptCipher);
            }
        } catch (IOException | IllegalBlockSizeException e) {
            throw new RuntimeException(e);
        }
        ENDPOINT.send(target, sealedObject);
    }

    @Override
    public Message blockingReceive() {
        Message receivedMessage = ENDPOINT.blockingReceive();
        
        SealedObject sealedObject = (SealedObject) receivedMessage.getPayload();
        return new Message(decryptMessage(sealedObject), receivedMessage.getSender());
    }

    @Override
    public Message nonBlockingReceive() {
        Message receivedMessage = ENDPOINT.nonBlockingReceive();
        if (receivedMessage == null) return null;
        
        SealedObject sealedObject = (SealedObject) receivedMessage.getPayload();
        return new Message(decryptMessage(sealedObject), receivedMessage.getSender());
    }

    private Serializable decryptMessage(SealedObject encryptedPayload) {
        Serializable unsealedObject;
        try {
            synchronized(decryptCipher) {
                unsealedObject = (Serializable) encryptedPayload.getObject(decryptCipher);
            }
        } catch (IOException | ClassNotFoundException | IllegalBlockSizeException | BadPaddingException e) {
            throw new RuntimeException(e);
        }

        return unsealedObject;
    }
}
